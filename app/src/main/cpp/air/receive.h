#pragma once
#include "dsp.h"

namespace mayak {
// Time is unsigned modulo 2^32. No detector looks back farther than its ring.
struct Channel {
    static constexpr int ring = 32768, sweepN = sweep/16;
    int mode, decimation, samples;
    unsigned cursor, pos;
    IQ basis[257], oscillator, stride;
    IQ history[ring];
    IQ reference[384];
    float matches[4][32];
    float strength, offset;
    bool locked, tiny;

    void init(int profile);
    void push(const short* input);
    void findBurst();
    void findSweeps();
    void demodulate(float* soft) const;
    void readTones(float* soft);
    IQ at(unsigned index) const { return history[index & (ring-1)]; }
};

struct Receiver {
    unsigned mask, time, written, read;
    short stream[512];
    Channel channels[Modes];
    Frame frames[12];
    float lastSoft[coded];
    unsigned lastTime;
    bool previous;
    void submit(Channel& ch);
    void result(const float* soft, const Channel& ch, bool combined);
};
} // namespace mayak
