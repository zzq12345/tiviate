cmake_minimum_required(VERSION 3.22.1)
project(avssoftbridge)

# AVS3 software decoding is cancelled (owner, 2026-12-24): avs3_jni.c now
# compiles only its stub path (nativeCreate returns 0, TvAvs3Soft.available
# is false, nothing claims AVS3) and the DIYP libuavs3d.so is no longer
# packaged or linked. The target stays so the JNI symbols exist if the
# class is ever loaded.
add_library(avs3bridge SHARED avs3_jni.c)
target_link_libraries(avs3bridge log)
# 16 KB page-size devices (new phones): NDK 26 links 4 KB-aligned segments by
# default and System.loadLibrary then fails there, silently disabling the
# AVS+/DRA software decoders on exactly the phones used to test them.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_link_options(avs3bridge PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
endif()

# AVS+ (cavs) + DRA (libdra) software bridge: statically links the
# Actions-built minimal FFmpeg prefix (tools/build-avs-ffmpeg.sh) when
# present for this ABI; otherwise stubs, and TvAvsSoft.available is false
# at runtime. AVS2/AVS3 are hardware-only; no davs2/uavs3d archives exist
# in the prefix any more.
add_library(avssoftbridge SHARED avssoft_jni.c)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_link_options(avssoftbridge PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
endif()
set(AVS_FFMPEG_PREFIX "${AVS_FFMPEG_DIR}/${ANDROID_ABI}")
if(AVS_FFMPEG_DIR AND EXISTS "${AVS_FFMPEG_PREFIX}/lib/libavcodec.a")
    target_compile_definitions(avssoftbridge PRIVATE HAVE_AVS_FFMPEG)
    target_include_directories(avssoftbridge PRIVATE "${AVS_FFMPEG_PREFIX}/include")
    foreach(lib avcodec swscale swresample avutil)
        add_library(avs_${lib} STATIC IMPORTED)
        set_target_properties(avs_${lib} PROPERTIES
            IMPORTED_LOCATION "${AVS_FFMPEG_PREFIX}/lib/lib${lib}.a")
    endforeach()
    target_link_libraries(avssoftbridge avs_avcodec avs_swscale avs_swresample avs_avutil
        z m log android)
elseif(AVS_FFMPEG_DIR)
    # A prefix was given (the Actions workflow always passes one) but the
    # static FFmpeg for this ABI is not there -- an incomplete cache restore
    # used to link stubs silently and ship an APK whose AVS+ software
    # fallback claims nothing. Fail the build instead.
    message(FATAL_ERROR
        "AVS_FFMPEG_DIR=${AVS_FFMPEG_DIR} but ${AVS_FFMPEG_PREFIX}/lib/libavcodec.a is missing; "
        "rerun tools/build-avs-ffmpeg.sh for ${ANDROID_ABI} (or clear the avs-ffmpeg cache)")
else()
    target_link_libraries(avssoftbridge log android)
endif()
