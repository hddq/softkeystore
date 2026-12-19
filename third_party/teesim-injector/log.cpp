// softkeystore: replaces TEESimulator's common/log_context.cpp with plain
// logcat output (tag "softkeystore-inject") plus stderr for the caller.
#include <android/log.h>
#include <stdarg.h>
#include <stdio.h>

#include <string>

#include "logging.hpp"

static thread_local std::string g_ctx;

extern "C" const char *teesim_log_context(void) { return g_ctx.c_str(); }
extern "C" void teesim_log_set_context(const char *ctx) { g_ctx = ctx ? ctx : ""; }
extern "C" const char *teesim_km_err_name(int32_t) { return "?"; }
extern "C" unsigned teesim_log_new_rid(void) { return 0; }

extern "C" void teesim_log(int prio, const char *sub, const char *fmt, ...) {
    char buf[1024];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    __android_log_print(prio, "softkeystore-inject", "%s%s%s", sub, *sub ? ": " : "", buf);
    if (prio >= ANDROID_LOG_WARN) fprintf(stderr, "%s\n", buf);
}
