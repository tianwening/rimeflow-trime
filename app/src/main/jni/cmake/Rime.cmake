# SPDX-FileCopyrightText: 2015 - 2024 Rime community
#
# SPDX-License-Identifier: GPL-3.0-or-later

# if you want to add some new plugins, add them to librime_jni/rime_jni.cc too
set(RIME_PLUGINS librime-lua librime-octagram librime-predict)

# symlink plugins
foreach(plugin ${RIME_PLUGINS})
  if(NOT EXISTS "${CMAKE_SOURCE_DIR}/librime/plugins/${plugin}")
    file(CREATE_LINK "${CMAKE_SOURCE_DIR}/${plugin}"
         "${CMAKE_SOURCE_DIR}/librime/plugins/${plugin}" COPY_ON_ERROR SYMBOLIC)
  endif()
endforeach()

# librime-lua depends on the thirdparty sources in a separate submodule.
if(NOT EXISTS "${CMAKE_SOURCE_DIR}/librime/plugins/librime-lua/thirdparty")
  file(CREATE_LINK "${CMAKE_SOURCE_DIR}/librime-lua-deps"
       "${CMAKE_SOURCE_DIR}/librime/plugins/librime-lua/thirdparty"
       COPY_ON_ERROR SYMBOLIC)
endif()

# librime
option(BUILD_TEST "Build librime tests" OFF)
option(BUILD_STATIC "Build librime statically" ON)
add_subdirectory(librime)
# librime 1.19.0 ODR-uses Code::kIndexCodeMaxLength without an out-of-class
# definition in debug builds. Keep the pinned release commit unchanged and
# provide the missing definition here until a newer librime release is adopted.
target_sources(rime-static PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/librime_compat.cc")
target_compile_options(
  rime-static PRIVATE "-Wno-error=deprecated-declarations")
target_link_libraries(rime-static PRIVATE trime-reproducible-build)
target_link_libraries(rime-lua-objs PRIVATE trime-reproducible-build)
target_link_libraries(rime-octagram-objs PRIVATE trime-reproducible-build)
if(ANDROID AND CMAKE_SIZEOF_VOID_P EQUAL 4 AND ANDROID_PLATFORM_LEVEL LESS 24)
  # Lua 5.4's lprefix.h defines _FILE_OFFSET_BITS=64, which triggers Bionic's
  # __USE_FILE_OFFSET64 guard and hides fseeko/ftello on 32-bit Android API < 24.
  target_compile_definitions(rime-lua-objs PRIVATE _FILE_OFFSET_BITS=32)
endif()
