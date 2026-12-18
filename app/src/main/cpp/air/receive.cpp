#include "receive.h"
#include "sequence.h"

namespace mayak {
#ifndef __wasm__
Receiver* create(unsigned mask) {
    auto rx = new Receiver;
    reset(rx,mask);
    return rx;
}
void destroy(Receiver* receiver) { delete receiver; }
#endif

void reset(Receiver* rx, unsigned mask) {
    rx->time = rx->written = rx->read = 0;
    rx->mask = mask & ((1u << Modes)-1u);
    rx->previous = false;
    for (auto& sample : rx->stream) sample = 0;
    for (int i=0; i<Modes; i++) if ((rx->mask>>i)&1) rx->channels[i].init(i);
}

void Receiver::result(const float* soft, const Channel& ch, bool combined) {
    Frame result = {};
    result.quality = decode(soft, result.wire,ch.tiny);
    result.mode = ch.mode;
    result.offset = short(ch.offset*10);
    result.combined = combined;
    if (combined && written != read) {
        const Frame& direct = frames[(written-1)%12];
        int diff = 0;
        for (int i=0; i<bytes; i++) diff |= direct.wire[i]^result.wire[i];
        if (!diff) return;
    }
    if (written-read >= 12) read++;
    frames[written++%12] = result;
}

void Receiver::submit(Channel& ch) {
    float soft[coded];
    if (tones(ch.mode)) ch.readTones(soft);
    else ch.demodulate(soft);
    if (ch.tiny) {
        int p=tinyCoded;
        for (int i=coded-1; i>=0; i--) soft[i]=order[i]<tinyCoded?soft[--p]:1.3f;
    }
    result(soft,ch,false);
    // Chase combining is opportunistic. A single burst is always tried first.
    // Different modes carry the same interleaved bits, so retries can help
    // even after changing frequency. Only an authenticated frame reaches chat.
    float dot = 0, e1 = 0, e2 = 0;
    if (previous && time-lastTime < 40*rate) {
        for (int i=0; i<coded; i++) {
            if (order[i]>=tinyCoded) continue;
            dot += lastSoft[i]*soft[i];
            e1 += lastSoft[i]*lastSoft[i];
            e2 += soft[i]*soft[i];
        }
    }
    bool combine = dot > .14f*root(e1*e2);
    for (int i=0; i<coded; i++)
        lastSoft[i] = combine ? clip(lastSoft[i]+soft[i],2.f) : soft[i];
    if (combine) result(lastSoft,ch,true);
    previous = true;
    lastTime = time;
}

void feed(Receiver* rx, const short* pcm, int count) {
    if (!rx || !pcm || count < 0 || count > block) return;
    for (int n=0; n<count; n++) {
        const unsigned p = rx->time++ & 255;
        rx->stream[p] = rx->stream[256+p] = pcm[n];
        if (rx->time & 3) continue;
        for (int m=0; m<Modes; m++) {
            if (!(rx->mask & (1u<<m))) continue;
            Channel& ch = rx->channels[m];
            if (rx->time & (ch.decimation-1)) continue;
            // The first/last tap are zero. The double buffer avoids a per-tap wrap.
            ch.push(rx->stream + 256 + p - 16*ch.decimation);
            if (ch.locked && ch.cursor-ch.pos >= unsigned(ch.samples+32)) {
                rx->submit(ch);
                ch.locked = false;
            }
        }
    }
}

bool poll(Receiver* receiver, Frame* frame) {
    if (!receiver || !frame || receiver->written == receiver->read) return false;
    *frame = receiver->frames[receiver->read++%12];
    return true;
}

int activity(const Receiver* rx) {
    if (!rx) return 0;
    float best = 0;
    int progress = 0;
    for (int m=0; m<Modes; m++) {
        if (!(rx->mask & (1u<<m))) continue;
        const Channel& ch = rx->channels[m];
        if (!ch.locked || ch.strength<=best || (tones(m) && ch.strength < .36f)) continue;
        best = ch.strength;
        progress = (m+1)*1000 + (ch.cursor-ch.pos)*999/(ch.samples+32);
    }
    return progress;
}
} // namespace mayak
