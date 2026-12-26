package app.tiviate.data.ai

import app.tiviate.data.EventLog
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/** The sherpa-onnx runtime (jar + .so) is not in this build, or the model could not be loaded. Never a crash. */
class SherpaUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Whether this build carries the sherpa-onnx Java API at all. The jar and libsherpa-onnx-jni.so are
 * compiled and injected by the build workflow (app/libs + jniLibs); a build without them still
 * compiles and runs, with the local source reporting this instead of crashing. That is why every
 * com.k2fsa.sherpa.onnx class is reached by reflection, never imported.
 */
object SherpaRuntime {
    @Volatile private var checked: Boolean? = null

    fun available(): Boolean = checked ?: runCatching {
        Class.forName("com.k2fsa.sherpa.onnx.OnlineRecognizer")
        true
    }.getOrDefault(false).also { checked = it }
}

/**
 * One streaming recognition session over a shared sherpa-onnx OnlineRecognizer, built exactly as
 * the FongMi custom build builds it (SherpaRecognizerPool): 16 kHz / 80-dim features, greedy
 * search, endpoint rules 1.2 s / 0.6 s trailing silence and a 12 s utterance cap, transducer
 * (encoder/decoder/joiner) or Paraformer (encoder/decoder, Cantonese pack) model config.
 *
 * Native calls are serialised on the recognizer instance, as sherpa-onnx does not document
 * concurrent decode on one recognizer. Call from one worker thread only.
 */
class SherpaSession internal constructor(
    val pack: SherpaLanguagePack,
    private val recognizer: Any,
    private val stream: Any,
    private val onRelease: (SherpaSession) -> Unit,
) {
    private var released = false

    /** Feeds 16 kHz mono samples, decodes what is ready, and returns the current text and whether an endpoint was hit. */
    fun accept(samples: FloatArray): Pair<String, Boolean> {
        if (released || samples.isEmpty()) return "" to false
        synchronized(recognizer) {
            call(stream, "acceptWaveform", arrayOf(FloatArray::class.java, Int::class.javaPrimitiveType!!), samples, SAMPLE_RATE)
            while (call(recognizer, "isReady", arrayOf(stream.javaClass), stream) as Boolean) {
                call(recognizer, "decode", arrayOf(stream.javaClass), stream)
            }
            val result = call(recognizer, "getResult", arrayOf(stream.javaClass), stream)
            val text = (call(result!!, "getText", emptyArray()) as? String).orEmpty().trim()
            val endpoint = call(recognizer, "isEndpoint", arrayOf(stream.javaClass), stream) as Boolean
            return text to endpoint
        }
    }

    /** Starts a fresh segment after an endpoint / forced final. */
    fun reset() {
        if (released) return
        synchronized(recognizer) { call(recognizer, "reset", arrayOf(stream.javaClass), stream) }
    }

    fun release() {
        if (released) return
        released = true
        synchronized(recognizer) { runCatching { call(stream, "release", emptyArray()) } }
        onRelease(this)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}

/**
 * Reference-counted OnlineRecognizer cache, one entry per language pack (the FongMi pool's shape):
 * loading a model takes seconds and a few hundred MB of native memory on TV boxes, so sessions
 * share one recognizer per pack and only the most recently used pack stays cached once idle.
 */
object SherpaRecognizerPool {
    private class Entry(val recognizer: Any) {
        var references = 0
    }

    private val entries = mutableMapOf<SherpaLanguagePack, Entry>()
    private var lastPack: SherpaLanguagePack? = null

    /** Blocks while the model loads; call from a worker thread. Throws [SherpaUnavailableException] honestly. */
    @Synchronized
    fun acquire(pack: SherpaLanguagePack): SherpaSession {
        val entry = entries.getOrPut(pack) { Entry(create(pack)) }
        entry.references++
        lastPack = pack
        releaseIdleExcept(pack)
        val stream = synchronized(entry.recognizer) { call(entry.recognizer, "createStream", emptyArray()) }
            ?: throw SherpaUnavailableException("sherpa-onnx could not create a stream")
        return SherpaSession(pack, entry.recognizer, stream) { release(it) }
    }

    @Synchronized
    private fun release(session: SherpaSession) {
        val entry = entries[session.pack] ?: return
        if (--entry.references > 0) return
        entry.references = 0
        // Keep the most recent pack cached for the next session; a superseded pack is freed at once.
        if (session.pack != lastPack) {
            entries.remove(session.pack)
            releaseRecognizer(entry.recognizer)
        }
    }

    /** Drops the cached recognizer for [pack] if idle (e.g. after the pack was deleted). */
    @Synchronized
    fun evict(pack: SherpaLanguagePack) {
        val entry = entries[pack] ?: return
        if (entry.references > 0) return
        entries.remove(pack)
        if (lastPack == pack) lastPack = null
        releaseRecognizer(entry.recognizer)
    }

    private fun releaseIdleExcept(keep: SherpaLanguagePack) {
        val idle = entries.filterKeys { it != keep }.filterValues { it.references == 0 }
        idle.forEach { (pack, entry) ->
            entries.remove(pack)
            releaseRecognizer(entry.recognizer)
        }
    }

    private fun releaseRecognizer(recognizer: Any) {
        synchronized(recognizer) { runCatching { call(recognizer, "release", emptyArray()) } }
    }

    private fun create(pack: SherpaLanguagePack): Any {
        if (!SherpaRuntime.available()) {
            throw SherpaUnavailableException("Local speech recognition is not in this build (no sherpa-onnx runtime)")
        }
        val files = SherpaModelManager.modelFiles(pack)
        if (files.isEmpty()) throw SherpaUnavailableException("Local speech model is not downloaded: ${pack.code}")
        fun path(slot: SherpaSlot): String {
            val file: File = files[slot] ?: throw SherpaUnavailableException("Local speech model file is missing: ${slot.fileName}")
            if (!file.isFile || file.length() == 0L) throw SherpaUnavailableException("Local speech model file is missing: ${file.name}")
            return file.absolutePath
        }
        val startedAt = System.currentTimeMillis()
        try {
            val modelBuilder = builder("com.k2fsa.sherpa.onnx.OnlineModelConfig")
            if (pack.paraformer) {
                val paraformer = builder("com.k2fsa.sherpa.onnx.OnlineParaformerModelConfig")
                call(paraformer, "setEncoder", arrayOf(String::class.java), path(SherpaSlot.ENCODER))
                call(paraformer, "setDecoder", arrayOf(String::class.java), path(SherpaSlot.DECODER))
                val built = build(paraformer)
                call(modelBuilder, "setParaformer", arrayOf(built.javaClass), built)
            } else {
                val transducer = builder("com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig")
                call(transducer, "setEncoder", arrayOf(String::class.java), path(SherpaSlot.ENCODER))
                call(transducer, "setDecoder", arrayOf(String::class.java), path(SherpaSlot.DECODER))
                call(transducer, "setJoiner", arrayOf(String::class.java), path(SherpaSlot.JOINER))
                val built = build(transducer)
                call(modelBuilder, "setTransducer", arrayOf(built.javaClass), built)
            }
            call(modelBuilder, "setTokens", arrayOf(String::class.java), path(SherpaSlot.TOKENS))
            // Phones get 4 decode threads; 4-core boxes (N1) stay at 2 to leave room for playback.
            call(modelBuilder, "setNumThreads", arrayOf(Int::class.javaPrimitiveType!!), if (Runtime.getRuntime().availableProcessors() >= 8) 4 else 2)
            call(modelBuilder, "setDebug", arrayOf(Boolean::class.javaPrimitiveType!!), false)
            val model = build(modelBuilder)

            val feature = builder("com.k2fsa.sherpa.onnx.FeatureConfig")
            call(feature, "setSampleRate", arrayOf(Int::class.javaPrimitiveType!!), SherpaSession.SAMPLE_RATE)
            call(feature, "setFeatureDim", arrayOf(Int::class.javaPrimitiveType!!), 80)

            fun rule(mustContainNonSilence: Boolean, minTrailingSilence: Float, minUtteranceLength: Float): Any {
                val rule = builder("com.k2fsa.sherpa.onnx.EndpointRule")
                call(rule, "setMustContainNonSilence", arrayOf(Boolean::class.javaPrimitiveType!!), mustContainNonSilence)
                call(rule, "setMinTrailingSilence", arrayOf(Float::class.javaPrimitiveType!!), minTrailingSilence)
                call(rule, "setMinUtteranceLength", arrayOf(Float::class.javaPrimitiveType!!), minUtteranceLength)
                return build(rule)
            }
            val endpoint = builder("com.k2fsa.sherpa.onnx.EndpointConfig")
            val rule1 = rule(false, 1.2f, 0f)
            val rule2 = rule(true, 0.6f, 0f)
            val rule3 = rule(false, 0f, 12f)
            call(endpoint, "setRule1", arrayOf(rule1.javaClass), rule1)
            call(endpoint, "setRule2", arrayOf(rule2.javaClass), rule2)
            call(endpoint, "setRule3", arrayOf(rule3.javaClass), rule3)

            val config = builder("com.k2fsa.sherpa.onnx.OnlineRecognizerConfig")
            val featureBuilt = build(feature)
            call(config, "setFeatureConfig", arrayOf(featureBuilt.javaClass), featureBuilt)
            call(config, "setOnlineModelConfig", arrayOf(model.javaClass), model)
            call(config, "setDecodingMethod", arrayOf(String::class.java), "greedy_search")
            call(config, "setEnableEndpoint", arrayOf(Boolean::class.javaPrimitiveType!!), true)
            val endpointBuilt = build(endpoint)
            call(config, "setEndpointConfig", arrayOf(endpointBuilt.javaClass), endpointBuilt)

            val recognizerClass = Class.forName("com.k2fsa.sherpa.onnx.OnlineRecognizer")
            val configBuilt = build(config)
            val recognizer = recognizerClass.getConstructor(configBuilt.javaClass).newInstance(configBuilt)
            EventLog.note("Assistant", "local speech model loaded: ${pack.code} in ${System.currentTimeMillis() - startedAt} ms")
            return recognizer
        } catch (e: SherpaUnavailableException) {
            throw e
        } catch (e: InvocationTargetException) {
            throw SherpaUnavailableException("Local speech recognition failed to load: ${e.targetException?.message ?: e.targetException?.javaClass?.simpleName}", e.targetException)
        } catch (e: LinkageError) {
            throw SherpaUnavailableException("Local speech recognition is not in this build (no sherpa-onnx runtime)", e)
        } catch (e: Exception) {
            throw SherpaUnavailableException("Local speech recognition failed to load: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }
}

private fun builder(className: String): Any =
    Class.forName(className).getMethod("builder").invoke(null)
        ?: throw SherpaUnavailableException("sherpa-onnx builder missing: $className")

private fun build(builder: Any): Any =
    call(builder, "build", emptyArray()) ?: throw SherpaUnavailableException("sherpa-onnx build() returned nothing")

/**
 * Reflective call that matches parameter types by assignability, so builder setters taking the
 * built config type (or a supertype) are found without importing the sherpa classes.
 */
internal fun call(target: Any, name: String, parameterTypes: Array<Class<*>>, vararg args: Any?): Any? {
    val method = findMethod(target.javaClass, name, parameterTypes)
        ?: throw SherpaUnavailableException("sherpa-onnx method missing: ${target.javaClass.name}.$name")
    return try {
        method.invoke(target, *args)
    } catch (e: InvocationTargetException) {
        throw e
    }
}

private fun findMethod(type: Class<*>, name: String, parameterTypes: Array<Class<*>>): Method? {
    var current: Class<*>? = type
    while (current != null) {
        current.declaredMethods.firstOrNull { method ->
            method.name == name && method.parameterCount == parameterTypes.size &&
                method.parameterTypes.zip(parameterTypes).all { (declared, actual) ->
                    declared == actual || declared.isAssignableFrom(actual) ||
                        (declared.isPrimitive && wrapperOf(declared) == actual) ||
                        (actual.isPrimitive && declared == wrapperOf(actual))
                }
        }?.let { it.isAccessible = true; return it }
        current = current.superclass
    }
    return null
}

private fun wrapperOf(primitive: Class<*>): Class<*> = when (primitive) {
    Boolean::class.javaPrimitiveType -> Boolean::class.javaObjectType
    Int::class.javaPrimitiveType -> Int::class.javaObjectType
    Float::class.javaPrimitiveType -> Float::class.javaObjectType
    Long::class.javaPrimitiveType -> Long::class.javaObjectType
    Double::class.javaPrimitiveType -> Double::class.javaObjectType
    else -> primitive
}
