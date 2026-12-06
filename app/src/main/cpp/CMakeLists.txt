cmake_minimum_required(VERSION 3.18.1)

project("mineserve_frp" C ASM)

set(CMAKE_C_STANDARD 11)

# 16KB 页设备的 ELF 对齐要求（Android 15+）。加在全局：所有产物统一吃这条。
add_link_options(-Wl,-z,max-page-size=16384)

# ─── libfrpcloader.so ─── frpc 启动器（dlopen 数据目录里的 libfrpc.so）
#
# 关键技巧：产物是**可执行文件**，但命名为 `libfrpcloader.so`。
# Android Gradle 插件按 *.so 收集 native 产物并打进 lib/<abi>/，安装后位于
# applicationInfo.nativeLibraryDir —— Android 允许从该目录 execve ELF，
# 而 app 数据目录（filesDir）自 API 29 起禁止执行。
# 文件后缀是 .so 不影响它是可执行 ELF：内核按 PT_INTERP 决定如何 exec。
#
# 为什么需要它：frpc 引擎（libfrpc.so，Go c-shared，约 15MB）要放在可写、
# 可独立于 APK 热更的数据目录里，但数据目录里的 ELF 不能直接执行。靠这个
# 常驻 lib/ 目录的小启动器去 dlopen 它，两个限制同时满足。
add_executable(frpcloader frpcloader.c)

set_target_properties(frpcloader PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
        OUTPUT_NAME "frpcloader")

# 显式声明 PIE：需要生成可被内核 exec 的 PT_INTERP 入口。
# max-page-size=16384：16KB 页设备的 ELF 对齐要求（Android 15+），不加会在
# 系统的「应用兼容性」清单里挂上"LOAD 区段未对齐"。
target_compile_options(frpcloader PRIVATE -fPIE)
target_link_options(frpcloader PRIVATE -fPIE -pie -Wl,-z,max-page-size=16384)

# dl：dlopen/dlsym/dlerror；log：__android_log_print（便于用 logcat 排查启动失败）。
target_link_libraries(frpcloader dl log)

# ─── libminexapty.so ─── JNI 原生伪终端与进程组信号桥接 ──────────────────────
add_library(minexapty SHARED pty_bridge.c)
target_link_libraries(minexapty log)

# ─── liblaunch.so ─── PIE JVM 启动器（dlopen FCL / Termux JRE 的 libjli.so） ──
add_executable(launch jvm_launcher.c)
set_target_properties(launch PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
        OUTPUT_NAME "launch")
target_compile_options(launch PRIVATE -fPIE)
target_link_options(launch PRIVATE -fPIE -pie -Wl,-z,max-page-size=16384)
target_link_libraries(launch dl log)

# ─── libphploader.so ─── 用户态静态 ELF 加载器（targetSdk 36 运行 AndroidPHP） ──
add_executable(phploader phploader.c)
set_target_properties(phploader PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
        OUTPUT_NAME "phploader")
target_compile_options(phploader PRIVATE -fPIE)
target_link_options(phploader PRIVATE -fPIE -pie -Wl,-z,max-page-size=16384)
target_link_libraries(phploader log)

# ─── libproot-loader.so + libproot.so ─── NDK 原生 PRoot（静态链接 talloc，16KB 对齐）
set(PROOT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/proot")
set(TALLOC_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/talloc")

add_executable(proot_loader
        "${PROOT_DIR}/loader/loader.c"
        "${PROOT_DIR}/loader/assembly.S"
)
set_target_properties(proot_loader PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
        OUTPUT_NAME "proot-loader")
target_include_directories(proot_loader PRIVATE "${PROOT_DIR}")
target_compile_options(proot_loader PRIVATE -fPIC -ffreestanding -O2)
target_link_options(proot_loader PRIVATE
        -static -nostdlib
        -Wl,--no-gc-sections,-u,pokedata_workaround,--build-id=none,-Ttext=0x5400000000,--rosegment,-z,noexecstack,-z,max-page-size=16384
)

get_filename_component(NDK_TOOLCHAIN_BIN "${CMAKE_C_COMPILER}" DIRECTORY)
find_program(LLVM_NM_TOOL NAMES llvm-nm llvm-nm.exe HINTS "${NDK_TOOLCHAIN_BIN}" REQUIRED)
set(PROOT_LOADER_INFO_C "${CMAKE_CURRENT_BINARY_DIR}/loader-info.c")
add_custom_command(
        OUTPUT "${PROOT_LOADER_INFO_C}"
        COMMAND "${CMAKE_COMMAND}"
            "-DLLVM_NM=${LLVM_NM_TOOL}"
            "-DLOADER_BIN=$<TARGET_FILE:proot_loader>"
            "-DOUTPUT_FILE=${PROOT_LOADER_INFO_C}"
            -P "${CMAKE_CURRENT_SOURCE_DIR}/gen_loader_info.cmake"
        DEPENDS proot_loader "${CMAKE_CURRENT_SOURCE_DIR}/gen_loader_info.cmake"
        COMMENT "Generating PRoot loader-info.c"
)

add_executable(proot_bin
        "${TALLOC_DIR}/talloc.c"
        "${PROOT_LOADER_INFO_C}"
        "${PROOT_DIR}/cli/cli.c"
        "${PROOT_DIR}/cli/proot.c"
        "${PROOT_DIR}/cli/note.c"
        "${PROOT_DIR}/execve/enter.c"
        "${PROOT_DIR}/execve/exit.c"
        "${PROOT_DIR}/execve/shebang.c"
        "${PROOT_DIR}/execve/elf.c"
        "${PROOT_DIR}/execve/ldso.c"
        "${PROOT_DIR}/execve/auxv.c"
        "${PROOT_DIR}/execve/aoxp.c"
        "${PROOT_DIR}/path/binding.c"
        "${PROOT_DIR}/path/glue.c"
        "${PROOT_DIR}/path/canon.c"
        "${PROOT_DIR}/path/f2fs-bug.c"
        "${PROOT_DIR}/path/path.c"
        "${PROOT_DIR}/path/proc.c"
        "${PROOT_DIR}/path/temp.c"
        "${PROOT_DIR}/syscall/seccomp.c"
        "${PROOT_DIR}/syscall/syscall.c"
        "${PROOT_DIR}/syscall/chain.c"
        "${PROOT_DIR}/syscall/enter.c"
        "${PROOT_DIR}/syscall/exit.c"
        "${PROOT_DIR}/syscall/sysnum.c"
        "${PROOT_DIR}/syscall/socket.c"
        "${PROOT_DIR}/syscall/heap.c"
        "${PROOT_DIR}/syscall/rlimit.c"
        "${PROOT_DIR}/syscall/pipe_shadow.c"
        "${PROOT_DIR}/syscall/netlink_fds.c"
        "${PROOT_DIR}/tracee/tracee.c"
        "${PROOT_DIR}/tracee/mem.c"
        "${PROOT_DIR}/tracee/reg.c"
        "${PROOT_DIR}/tracee/event.c"
        "${PROOT_DIR}/tracee/seccomp.c"
        "${PROOT_DIR}/tracee/statx.c"
        "${PROOT_DIR}/ptrace/ptrace.c"
        "${PROOT_DIR}/ptrace/user.c"
        "${PROOT_DIR}/ptrace/wait.c"
        "${PROOT_DIR}/extension/extension.c"
        "${PROOT_DIR}/extension/ashmem_memfd/ashmem_memfd.c"
        "${PROOT_DIR}/extension/kompat/kompat.c"
        "${PROOT_DIR}/extension/fake_id0/chown.c"
        "${PROOT_DIR}/extension/fake_id0/getsockopt.c"
        "${PROOT_DIR}/extension/fake_id0/sendmsg.c"
        "${PROOT_DIR}/extension/fake_id0/socket.c"
        "${PROOT_DIR}/extension/fake_id0/open.c"
        "${PROOT_DIR}/extension/fake_id0/unlink.c"
        "${PROOT_DIR}/extension/fake_id0/rename.c"
        "${PROOT_DIR}/extension/fake_id0/chmod.c"
        "${PROOT_DIR}/extension/fake_id0/utimensat.c"
        "${PROOT_DIR}/extension/fake_id0/access.c"
        "${PROOT_DIR}/extension/fake_id0/exec.c"
        "${PROOT_DIR}/extension/fake_id0/link.c"
        "${PROOT_DIR}/extension/fake_id0/symlink.c"
        "${PROOT_DIR}/extension/fake_id0/mk.c"
        "${PROOT_DIR}/extension/fake_id0/stat.c"
        "${PROOT_DIR}/extension/fake_id0/helper_functions.c"
        "${PROOT_DIR}/extension/fake_id0/fake_id0.c"
        "${PROOT_DIR}/extension/hidden_files/hidden_files.c"
        "${PROOT_DIR}/extension/mountinfo/mountinfo.c"
        "${PROOT_DIR}/extension/port_switch/port_switch.c"
        "${PROOT_DIR}/extension/sysvipc/sysvipc.c"
        "${PROOT_DIR}/extension/sysvipc/sysvipc_msg.c"
        "${PROOT_DIR}/extension/sysvipc/sysvipc_sem.c"
        "${PROOT_DIR}/extension/sysvipc/sysvipc_shm.c"
        "${PROOT_DIR}/extension/link2symlink/link2symlink.c"
        "${PROOT_DIR}/extension/fix_symlink_size/fix_symlink_size.c"
)
set_target_properties(proot_bin PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
        OUTPUT_NAME "proot")
target_include_directories(proot_bin PRIVATE "${PROOT_DIR}" "${TALLOC_DIR}")
target_compile_definitions(proot_bin PRIVATE
        _FILE_OFFSET_BITS=64
        _GNU_SOURCE
        PROOT_UNBUNDLE_LOADER="/system/bin"
)
target_compile_options(proot_bin PRIVATE -fPIE -O2 -ffunction-sections -fdata-sections -Wno-unused-parameter -Wno-sign-compare -Wno-deprecated-declarations)
target_link_options(proot_bin PRIVATE -fPIE -pie -Wl,--gc-sections,-z,noexecstack,-z,max-page-size=16384)

# ─── libmksh.so ─── NDK 原生 mksh 交互式终端与脚本执行器（16KB 对齐） ────────
# 注意：不要命名为 libshell.so，该文件名与腾讯乐固加固壳冲突，会被查壳工具误报。
set(MKSH_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/mksh")
add_executable(shell_bin
        "${MKSH_DIR}/edit.c"
        "${MKSH_DIR}/eval.c"
        "${MKSH_DIR}/exec.c"
        "${MKSH_DIR}/expr.c"
        "${MKSH_DIR}/funcs.c"
        "${MKSH_DIR}/histrap.c"
        "${MKSH_DIR}/jobs.c"
        "${MKSH_DIR}/lalloc.c"
        "${MKSH_DIR}/lex.c"
        "${MKSH_DIR}/main.c"
        "${MKSH_DIR}/misc.c"
        "${MKSH_DIR}/shf.c"
        "${MKSH_DIR}/strlcpy.c"
        "${MKSH_DIR}/syn.c"
        "${MKSH_DIR}/tree.c"
        "${MKSH_DIR}/ulimit.c"
        "${MKSH_DIR}/var.c"
)
set_target_properties(shell_bin PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
        OUTPUT_NAME "mksh")
target_include_directories(shell_bin PRIVATE "${MKSH_DIR}")
target_compile_definitions(shell_bin PRIVATE
        MKSH_USE_AUTOCONF_H
        MKSH_ASSUME_UTF8=1
)
target_compile_options(shell_bin PRIVATE -fPIE -O2 -ffunction-sections -fdata-sections -Wno-unused-parameter -Wno-sign-compare)
target_link_options(shell_bin PRIVATE -fPIE -pie -Wl,--gc-sections,-z,noexecstack,-z,max-page-size=16384)
