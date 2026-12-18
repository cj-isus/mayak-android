#include "receive.h"

// A worker gets its own instance, buffers and decoder. No malloc, WASI,
// Emscripten, or runtime downloads are needed.
namespace {
mayak::Receiver rx;
mayak::Frame frame;
short pcm[mayak::longest];
}
extern "C" {
void* memset(void* out, int c, unsigned long n) {
    auto* a = (unsigned char*)out;
    while (n--) *a++ = (unsigned char)c;
    return out;
}
void* memcpy(void* out, const void* src, unsigned long n) {
    auto* a = (unsigned char*)out;
    auto* b = (const unsigned char*)src;
    while (n--) *a++ = *b++;
    return out;
}
void init(unsigned mask) { mayak::reset(&rx,mask); }
short* samples() { return pcm; }
unsigned char* packet() { return frame.wire; }
int send(int mode) { return mayak::modulate(frame.wire,mode,pcm); }
void listen(int count) { mayak::feed(&rx,pcm,count); }
int read() { return mayak::poll(&rx,&frame) ? 1 : 0; }
int activity() { return mayak::activity(&rx); }
int shift() { return frame.offset; }
}
