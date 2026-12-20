// libxray.so (Mini build: SSH only, no Xray): JNI entry points for com.rdx.lite.Core.
package main

/*
#include <jni.h>
#include <stdlib.h>
static const char* rdxGet(JNIEnv* e, jstring s) { return (*e)->GetStringUTFChars(e, s, 0); }
static void rdxRel(JNIEnv* e, jstring s, const char* c) { (*e)->ReleaseStringUTFChars(e, s, c); }
static jstring rdxNew(JNIEnv* e, const char* c) { return (*e)->NewStringUTF(e, c); }
*/
import "C"

import (
	"runtime/debug"
	"unsafe"

	rdx "rdxlite/mini"
)

func gostr(env *C.JNIEnv, s C.jstring) string {
	c := C.rdxGet(env, s)
	defer C.rdxRel(env, s, c)
	return C.GoString(c)
}

func jstr(env *C.JNIEnv, s string) C.jstring {
	c := C.CString(s)
	defer C.free(unsafe.Pointer(c))
	return C.rdxNew(env, c)
}

//export Java_com_rdx_lite_Core_start
func Java_com_rdx_lite_Core_start(env *C.JNIEnv, _ C.jclass, link C.jstring, port C.jint) C.jstring {
	if err := rdx.Start(gostr(env, link), uint32(port)); err != nil {
		return jstr(env, err.Error())
	}
	return jstr(env, "")
}

//export Java_com_rdx_lite_Core_check
func Java_com_rdx_lite_Core_check(env *C.JNIEnv, _ C.jclass, link C.jstring) C.jstring {
	if err := rdx.Check(gostr(env, link)); err != nil {
		return jstr(env, err.Error())
	}
	return jstr(env, "")
}

//export Java_com_rdx_lite_Core_delay
func Java_com_rdx_lite_Core_delay(env *C.JNIEnv, _ C.jclass, link C.jstring, timeout C.jint) C.jint {
	return C.jint(rdx.Delay(gostr(env, link), int(timeout)))
}

//export Java_com_rdx_lite_Core_stop
func Java_com_rdx_lite_Core_stop(env *C.JNIEnv, _ C.jclass) {
	rdx.Stop()
}

func init() {
	// low-RAM phones: collect often, keep the Go heap small
	debug.SetGCPercent(20)
	debug.SetMemoryLimit(48 << 20)
}

func main() {}
