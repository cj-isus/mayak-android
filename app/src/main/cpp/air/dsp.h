#pragma once
#include "air.h"
#ifdef __wasm__
extern "C" double sin(double);
extern "C" double cos(double);
extern "C" double exp(double);
extern "C" double atan2(double, double);
#else
#include <cmath>
#endif

namespace mayak {
constexpr double pi = 3.14159265358979323846;
constexpr double tau = 2*pi;
constexpr int rate = 48000, coded = 780, symbols = 1128;
constexpr int sweep = 2304, period = 1344, fft = 1024;
constexpr int tinyBytes=32, tinyCoded=2*(tinyBytes*8+6), tinySymbols=192+9*72;
constexpr int burstLength(int m, bool tiny) {
    return (m==Steady || m==Upper) ? 2*sweep + period*(tiny ? tinyCoded : coded)/4 :
        (tiny ? tinySymbols : symbols) * (m==Fast ? 32 : m==Balanced ? 64 : 16);
}
constexpr int firstBin(int m) { return m == Upper ? 472 : 440; }
constexpr int step(int m) { return m == Fast ? 32 : m == Balanced ? 64 : 16; }
constexpr bool tones(int m) { return m == Steady || m == Upper; }
constexpr double center(int m) {
    return m == Fast ? 21750 : m == Balanced ? 20925 : m == Audible ? 6000 :
        (firstBin(m) + 7.5)*rate/fft;
}
inline float absf(float a) { return a < 0 ? -a : a; }
inline float clip(float x, float top) { return x < -top ? -top : x > top ? top : x; }
inline float root(float x) { return __builtin_sqrtf(x); }

struct IQ {
    float x, y;
    IQ operator+(IQ b) const { return {x + b.x, y + b.y}; }
    IQ operator-(IQ b) const { return {x - b.x, y - b.y}; }
    IQ operator*(IQ b) const { return {x*b.x - y*b.y, x*b.y + y*b.x}; }
    IQ operator*(float f) const { return {x*f, y*f}; }
    IQ conj() const { return {x, -y}; }
    float power() const { return x*x + y*y; }
    float phase() const { return float(atan2(y,x)); }
};
inline IQ wave(double a) { return {float(cos(a)), float(sin(a))}; }
inline IQ unrotate(IQ z, int index) {
    switch (index & 3) {
        case 1: return {z.y, -z.x};
        case 2: return {-z.x, -z.y};
        case 3: return {-z.y, z.x};
        default: return z;
    }
}
inline int parity(unsigned x) { return __builtin_parity(x); }
void encode(const Byte* frame, Byte* bits);
int decode(const float* soft, Byte* frame, bool tiny);
void shape(const int* signs, int count, int width, double carrier, short* output, IQ* reference);
} // namespace mayak
