/*
 * libphploader.so —— 用户态静态 ELF 加载器（用于 targetSdk >= 29 运行 AndroidPHP）
 *
 * 背景：
 *   ItzxDwi/AndroidPHP 发布的 arm64 PHP 8.2 为固定虚拟地址（0x400000）的静态 ET_EXEC ELF，
 *   Segment 对齐为 0x10000（天然兼容 16KB 页），无 PT_INTERP / PT_DYNAMIC。
 *   targetSdk >= 29 禁止直接 execve app_data_file 中的可执行文件，但 nativeLibraryDir
 *   下的 PIE 程序允许运行，并通过 mmap(PROT_READ|PROT_EXEC) 映射只读(0444) ELF 后直接跳转入口。
 *
 * 用法：
 *   libphploader.so <php_binary_path> [php_args...]
 */

#include <android/log.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define TAG "MinexaPhpLoader"
#define LOGE(...)                                                    \
    do {                                                             \
        __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__);    \
        fprintf(stderr, "[libphploader] ");                          \
        fprintf(stderr, __VA_ARGS__);                                \
        fputc('\n', stderr);                                         \
        fflush(stderr);                                              \
    } while (0)

#ifndef __aarch64__
#error "libphploader currently supports arm64-v8a (aarch64) only"
#endif

static uintptr_t page_down(uintptr_t v, size_t ps) {
    return v & ~((uintptr_t)ps - 1);
}

static uintptr_t page_up(uintptr_t v, size_t ps) {
    return (v + ps - 1) & ~((uintptr_t)ps - 1);
}

static int pf_to_prot(Elf64_Word flags) {
    int prot = 0;
    if (flags & PF_R) prot |= PROT_READ;
    if (flags & PF_W) prot |= PROT_WRITE;
    if (flags & PF_X) prot |= PROT_EXEC;
    return prot;
}

static int check_no_self_overlap(uintptr_t seg_start, uintptr_t seg_end) {
    int fd = open("/proc/self/maps", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0; // /proc restricted on hardened ROMs: do not block launch
    char buf[4096];
    char line[512];
    size_t line_len = 0;
    ssize_t n;
    int conflict = 0;
    while (!conflict && (n = read(fd, buf, sizeof(buf))) > 0) {
        for (ssize_t i = 0; i < n; i++) {
            char c = buf[i];
            if (c == '\n') {
                line[line_len] = '\0';
                unsigned long long ms = 0, me = 0;
                if (sscanf(line, "%llx-%llx", &ms, &me) == 2) {
                    if ((uintptr_t)ms < seg_end && (uintptr_t)me > seg_start) {
                        LOGE("目标地址 [%#lx..%#lx] 与宿主进程映射 [%llx..%llx] 冲突",
                             (unsigned long)seg_start, (unsigned long)seg_end, ms, me);
                        conflict = 1;
                        break;
                    }
                }
                line_len = 0;
            } else if (line_len + 1 < sizeof(line)) {
                line[line_len++] = c;
            }
        }
    }
    close(fd);
    return conflict ? -1 : 0;
}

extern char **environ;

int main(int argc, char **argv) {
    if (argc < 2) {
        LOGE("用法: %s <static_elf_path> [args...]", argv[0]);
        return 127;
    }
    const char *elf_path = argv[1];
    int fd = open(elf_path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        LOGE("打开 %s 失败: %s", elf_path, strerror(errno));
        return 127;
    }

    Elf64_Ehdr eh;
    if (pread(fd, &eh, sizeof(eh), 0) != (ssize_t)sizeof(eh)) {
        LOGE("读取 ELF 头失败: %s", elf_path);
        close(fd);
        return 127;
    }
    if (memcmp(eh.e_ident, ELFMAG, SELFMAG) != 0 ||
        eh.e_ident[EI_CLASS] != ELFCLASS64 ||
        eh.e_machine != EM_AARCH64 ||
        eh.e_type != ET_EXEC ||
        eh.e_phnum == 0 || eh.e_phnum > 32) {
        LOGE("不支持的 ELF 格式 (type=%u machine=%u)", eh.e_type, eh.e_machine);
        close(fd);
        return 127;
    }

    size_t ph_bytes = (size_t)eh.e_phnum * sizeof(Elf64_Phdr);
    Elf64_Phdr *phdrs = (Elf64_Phdr *)calloc(eh.e_phnum, sizeof(Elf64_Phdr));
    if (!phdrs || pread(fd, phdrs, ph_bytes, (off_t)eh.e_phoff) != (ssize_t)ph_bytes) {
        LOGE("读取 Program Headers 失败");
        free(phdrs);
        close(fd);
        return 127;
    }

    size_t page_size = (size_t)sysconf(_SC_PAGESIZE);
    if (page_size == 0) page_size = 4096;

    // 映射前检查是否存在 PT_INTERP 与宿主地址空间碰撞
    for (int i = 0; i < eh.e_phnum; i++) {
        Elf64_Phdr *p = &phdrs[i];
        if (p->p_type == PT_INTERP) {
            LOGE("不支持带 PT_INTERP 的动态可执行文件: %s", elf_path);
            free(phdrs);
            close(fd);
            return 127;
        }
        if (p->p_type != PT_LOAD || p->p_memsz == 0) continue;
        uintptr_t seg_start = page_down(p->p_vaddr, page_size);
        uintptr_t seg_end = page_up(p->p_vaddr + p->p_memsz, page_size);
        if (seg_start < page_size || seg_end <= seg_start ||
            check_no_self_overlap(seg_start, seg_end) != 0) {
            free(phdrs);
            close(fd);
            return 126;
        }
    }

    uintptr_t phdr_vaddr = 0;
    for (int i = 0; i < eh.e_phnum; i++) {
        Elf64_Phdr *p = &phdrs[i];
        if (p->p_type != PT_LOAD || p->p_memsz == 0) continue;

        uintptr_t seg_start = page_down(p->p_vaddr, page_size);
        uintptr_t seg_end = page_up(p->p_vaddr + p->p_memsz, page_size);
        uintptr_t file_end = p->p_vaddr + p->p_filesz;
        uintptr_t map_file_end = page_up(file_end, page_size);
        off_t file_off = (off_t)page_down(p->p_offset, page_size);

        if (p->p_offset <= eh.e_phoff && eh.e_phoff < p->p_offset + p->p_filesz) {
            phdr_vaddr = p->p_vaddr + (eh.e_phoff - p->p_offset);
        }

        // 只在需要写入 BSS 尾页清零或段本身可写时授予 PROT_WRITE，避免纯代码段经历 RW->RX
        int need_bss_zero = (p->p_memsz > p->p_filesz && map_file_end > file_end);
        int init_prot = PROT_READ | ((need_bss_zero || (p->p_flags & PF_W)) ? PROT_WRITE : 0);

        size_t file_map_len = (size_t)(map_file_end - seg_start);
        void *mapped = mmap((void *)seg_start, file_map_len,
                            init_prot, MAP_PRIVATE | MAP_FIXED, fd, file_off);
        if (mapped == MAP_FAILED) {
            LOGE("mmap 映射失败 [%#lx..%#lx]: %s",
                 (unsigned long)seg_start, (unsigned long)map_file_end, strerror(errno));
            free(phdrs);
            close(fd);
            return 126;
        }

        if (seg_end > map_file_end) {
            void *bss = mmap((void *)map_file_end, (size_t)(seg_end - map_file_end),
                             PROT_READ | PROT_WRITE,
                             MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
            if (bss == MAP_FAILED) {
                LOGE("mmap bss 失败: %s", strerror(errno));
                free(phdrs);
                close(fd);
                return 126;
            }
        }

        if (need_bss_zero) {
            size_t tail = (size_t)(map_file_end - file_end);
            size_t bss_in_page = (size_t)(p->p_memsz - p->p_filesz);
            memset((void *)file_end, 0, tail < bss_in_page ? tail : bss_in_page);
        }

        int final_prot = pf_to_prot(p->p_flags);
        if (final_prot != init_prot) {
            if (mprotect((void *)seg_start, (size_t)(seg_end - seg_start), final_prot) != 0) {
                LOGE("mprotect(%#x) 失败 [%#lx..%#lx]: %s", final_prot,
                     (unsigned long)seg_start, (unsigned long)seg_end, strerror(errno));
                free(phdrs);
                close(fd);
                return 126;
            }
        }
    }
    close(fd);
    free(phdrs);

    // 分配 8MB 用户态主栈 + 栈底 1 页 PROT_NONE 溢出警戒页（惰性按页分配物理内存）
    int envc = 0;
    while (environ && environ[envc]) envc++;
    int target_argc = argc - 1;

    static uint8_t rand_bytes[16];
    for (size_t i = 0; i < sizeof(rand_bytes); i++) {
        rand_bytes[i] = (uint8_t)((getpid() * 131 + i * 37) ^ 0xA5);
    }

    uintptr_t vdso = (uintptr_t)getauxval(AT_SYSINFO_EHDR);
    size_t aux_pairs = 13 + (vdso != 0 ? 1 : 0);

    size_t usable_stack = 8u * 1024u * 1024u;
    size_t total_stack = page_size + usable_stack;
    void *stack_mem = mmap(NULL, total_stack, PROT_READ | PROT_WRITE,
                           MAP_PRIVATE | MAP_ANONYMOUS | MAP_STACK, -1, 0);
    if (stack_mem == MAP_FAILED) {
        LOGE("分配用户栈失败: %s", strerror(errno));
        return 126;
    }
    mprotect(stack_mem, page_size, PROT_NONE);

    uintptr_t *sp = (uintptr_t *)((uintptr_t)stack_mem + total_stack);
    size_t words = 1 + (size_t)target_argc + 1 + (size_t)envc + 1 + aux_pairs * 2;
    if (words % 2 != 0) sp--; // 保持 ARM64 SP 16 字节对齐
    sp -= words;

    size_t idx = 0;
    sp[idx++] = (uintptr_t)target_argc;
    for (int i = 0; i < target_argc; i++) {
        sp[idx++] = (uintptr_t)argv[i + 1];
    }
    sp[idx++] = 0;
    for (int i = 0; i < envc; i++) {
        sp[idx++] = (uintptr_t)environ[i];
    }
    sp[idx++] = 0;

    sp[idx++] = AT_PHDR;         sp[idx++] = phdr_vaddr ? phdr_vaddr : 0x400040;
    sp[idx++] = AT_PHENT;        sp[idx++] = eh.e_phentsize;
    sp[idx++] = AT_PHNUM;        sp[idx++] = eh.e_phnum;
    sp[idx++] = AT_PAGESZ;       sp[idx++] = page_size;
    sp[idx++] = AT_ENTRY;        sp[idx++] = eh.e_entry;
    sp[idx++] = AT_RANDOM;       sp[idx++] = (uintptr_t)rand_bytes;
    sp[idx++] = AT_EXECFN;       sp[idx++] = (uintptr_t)elf_path;
    if (vdso != 0) {
        sp[idx++] = AT_SYSINFO_EHDR;
        sp[idx++] = vdso;
    }
    sp[idx++] = AT_UID;          sp[idx++] = (uintptr_t)getuid();
    sp[idx++] = AT_EUID;         sp[idx++] = (uintptr_t)geteuid();
    sp[idx++] = AT_GID;          sp[idx++] = (uintptr_t)getgid();
    sp[idx++] = AT_EGID;         sp[idx++] = (uintptr_t)getegid();
    sp[idx++] = AT_SECURE;       sp[idx++] = 0;
    sp[idx++] = AT_NULL;         sp[idx++] = 0;

    uintptr_t entry = (uintptr_t)eh.e_entry;
    __asm__ volatile(
        "mov sp, %0\n"
        "mov x0, #0\n"
        "br %1\n"
        :
        : "r"(sp), "r"(entry)
        : "x0", "memory"
    );
    __builtin_unreachable();
}
