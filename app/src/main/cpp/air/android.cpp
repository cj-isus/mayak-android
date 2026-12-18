#include <jni.h>
#include <memory>
#include "air.h"

namespace {
mayak::Receiver* receiver(jlong address) {
    return reinterpret_cast<mayak::Receiver*>(address);
}
}
#define AIR(name) Java_app_mayak_transfer_AirModem_##name
extern "C" JNIEXPORT jlong JNICALL AIR(openNative)(JNIEnv*, jclass, jint mask) {
    return reinterpret_cast<jlong>(mayak::create(mask));
}
extern "C" JNIEXPORT void JNICALL AIR(closeNative)(JNIEnv*, jclass, jlong address) {
    mayak::destroy(receiver(address));
}
extern "C" JNIEXPORT void JNICALL AIR(resetNative)(JNIEnv*, jclass, jlong address, jint mask) {
    if (address) mayak::reset(receiver(address),mask);
}
extern "C" JNIEXPORT jint JNICALL AIR(consume)(JNIEnv* env, jclass, jlong address,
                                                jshortArray input, jint n) {
    if (!address || !input || n<0 || n>mayak::block || n>env->GetArrayLength(input)) return 0;
    short block[mayak::block];
    env->GetShortArrayRegion(input,0,n,block);
    mayak::feed(receiver(address),block,n);
    return mayak::activity(receiver(address));
}
extern "C" JNIEXPORT jbyteArray JNICALL AIR(next)(JNIEnv* env, jclass, jlong address) {
    mayak::Frame frame;
    if (!mayak::poll(receiver(address),&frame)) return nullptr;
    jbyteArray out = env->NewByteArray(53);
    if (!out) return nullptr;
    env->SetByteArrayRegion(out,0,48,reinterpret_cast<jbyte*>(frame.wire));
    const jbyte info[] = {jbyte(frame.mode),jbyte(frame.quality),jbyte(frame.combined),
            jbyte(frame.offset >> 8), jbyte(frame.offset)};
    env->SetByteArrayRegion(out,48,5,info);
    return out;
}
extern "C" JNIEXPORT jshortArray JNICALL AIR(encode)(JNIEnv* env, jclass, jbyteArray input, jint mode) {
    if (!input || env->GetArrayLength(input) != mayak::bytes || !mayak::duration(mode)) return nullptr;
    mayak::Byte wire[mayak::bytes];
    env->GetByteArrayRegion(input,0,mayak::bytes,reinterpret_cast<jbyte*>(wire));
    const int count=mayak::duration(mode,wire);
    auto pcm = std::make_unique<short[]>(count);
    mayak::modulate(wire,mode,pcm.get());
    jshortArray out = env->NewShortArray(count);
    if (out) env->SetShortArrayRegion(out,0,count,pcm.get());
    return out;
}
