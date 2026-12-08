#!/usr/bin/env python3
"""Compile the production argv flattener with host nofault/argv stubs.
No kernel module is loaded. This checks bounds and diagnostic behavior, not KMI.
"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]

class SulogBoundsTest(unittest.TestCase):
    def test_production_flattener_bounds(self):
        source = (ROOT / 'kernel/sulog/event.c').read_text()
        start = source.index('static __u32 csu_sulog_flatten_argv(')
        end = source.index('\nstatic struct csu_sulog_pending_event', start)
        function = source[start:end]
        defines = '\n'.join(re.findall(r'^#define CSU_SULOG_MAX_ARG_(?:STRINGS|CHUNK) .+$', source, re.M))
        harness = r'''
#include <assert.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#define __user
#define __u32 uint32_t
#define min_t(type, a, b) ((type)(a) < (type)(b) ? (type)(a) : (type)(b))
#define IS_ERR(p) ((intptr_t)(p) == -1)
#define untagged_addr(p) (p)
#define current NULL
struct user_arg_ptr { const char *const *ptr; };
static unsigned probes;
static bool stopped;
static bool fatal_signal_pending(void *task) { (void)task; return stopped; }
static struct user_arg_ptr csu_sulog_user_argv(const char *const *p) {
    struct user_arg_ptr a = { p }; return a;
}
static const char *csu_sulog_get_user_arg_ptr(struct user_arg_ptr a, int i) {
    ++probes; return a.ptr[i];
}
static long strncpy_from_user_nofault(char *out, const void *src, size_t n) {
    if ((intptr_t)src == -1) return -1;
    size_t len = strnlen(src, n);
    memcpy(out, src, len);
    if (len < n) out[len] = 0;
    return (long)len;
}
static __u32 csu_sulog_copy_empty_string(char *dst) { dst[0] = 0; return 1; }
'''
        tests = r'''
int main(void) {
    char out[128];
    const char *normal[] = {"echo", "hello", NULL};
    assert(csu_sulog_flatten_argv(normal, out, sizeof(out)) == 11);
    assert(strcmp(out, "echo hello") == 0);
    const char *empty[CSU_SULOG_MAX_ARG_STRINGS + 8];
    for (size_t i=0; i<sizeof(empty)/sizeof(empty[0]); i++) empty[i] = "";
    probes = 0;
    assert(csu_sulog_flatten_argv(empty, out, sizeof(out)) == 1);
    assert(probes == CSU_SULOG_MAX_ARG_STRINGS);
    const char *with_empty[] = {"echo", "", "tail", NULL};
    assert(csu_sulog_flatten_argv(with_empty, out, sizeof(out)) == 10);
    assert(strcmp(out, "echo tail") == 0);
    probes = 0;
    stopped = true;
    assert(csu_sulog_flatten_argv(normal, out, sizeof(out)) == 1);
    assert(probes == 0);
    stopped = false;
    assert(csu_sulog_flatten_argv(NULL, out, sizeof(out)) == 1);
    assert(csu_sulog_flatten_argv(normal, out, 0) == 0);
    assert(csu_sulog_flatten_argv(normal, out, 1) == 1 && out[0] == 0);
    const char *bad[] = {(const char *)-1, NULL};
    assert(csu_sulog_flatten_argv(bad, out, sizeof(out)) == 1 && out[0] == 0);
    const char *shortened[] = {"longword", "tail", NULL};
    assert(csu_sulog_flatten_argv(shortened, out, 5) == 5);
    assert(strcmp(out, "long") == 0);
    puts("SULOG_BOUNDS_OK: production function, empty argv, bounded probes, cancellation, null/fault/short buffers");
    return 0;
}
'''
        with tempfile.TemporaryDirectory(prefix='claudsu-sulog-') as directory:
            path = Path(directory)
            (path / 'test.c').write_text(harness + defines + '\n' + function + tests)
            subprocess.run(['cc', '-std=gnu11', '-O2', '-Wall', '-Wextra', str(path/'test.c'), '-o', str(path/'test')], check=True)
            result = subprocess.run([str(path/'test')], check=True, text=True, capture_output=True, timeout=5)
            print(result.stdout, end='')

if __name__ == '__main__':
    unittest.main()
