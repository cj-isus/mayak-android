#pragma once

// The DSP has no Android or browser dependencies. A single decoder consumes a
// mono 48 kHz stream in consecutive blocks. Frames are always untrusted bytes:
// only the application can check the authentication tag and replay window.
namespace mayak {
using Byte = unsigned char;
constexpr int bytes = 48, block = 4096, longest = 266688;
enum Mode { Fast, Balanced, Steady, Upper, Audible, Modes };
constexpr unsigned quiet = (1u << Audible) - 1;
struct Frame {
    Byte wire[bytes];
    Byte mode;
    Byte quality; // percentage of transmitted coded bits matching the survivor
    Byte combined;
    short offset; // estimated frequency offset in tenths of Hz
};
struct Receiver;
int duration(int mode, const Byte* wire=nullptr);
int modulate(const Byte* wire, int mode, short* pcm);
Receiver* create(unsigned mask);
void destroy(Receiver* receiver);
void reset(Receiver* receiver, unsigned mask);
void feed(Receiver* receiver, const short* pcm, int count);
bool poll(Receiver* receiver, Frame* frame);
// 0 = idle, otherwise (mode + 1) * 1000 + progress in 1/1000 of a burst.
int activity(const Receiver* receiver);
} // namespace mayak
