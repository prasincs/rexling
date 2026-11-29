//go:build android

package main

/*
#cgo LDFLAGS: -llog
#include <stdlib.h>
#include <android/log.h>
static void rexnet_log(const char *tag, const char *text) { __android_log_write(ANDROID_LOG_INFO, tag, text); }
*/
import "C"

import "unsafe"

func androidLog(tag, text string) {
	t := C.CString(tag)
	s := C.CString(text)
	C.rexnet_log(t, s)
	C.free(unsafe.Pointer(s))
	C.free(unsafe.Pointer(t))
}
