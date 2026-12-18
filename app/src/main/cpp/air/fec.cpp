#include "dsp.h"
#include "sequence.h"

namespace mayak {
// Rate 1/2, K=7, the two standard octal generators, terminated in state zero.
// The common permutation scatters short erasures across the whole trellis.
void encode(const Byte* frame, Byte* bits) {
    Byte raw[coded];
    int state = 0;
    for (int i = 0; i < coded/2; i++) {
        const int bit = i < 384 ? (frame[i >> 3] >> (7-(i&7))) & 1 : 0;
        state = ((state << 1) | bit) & 127;
        raw[2*i] = parity(state & 0171);
        raw[2*i+1] = parity(state & 0133);
    }
    for (int i=0; i<coded; i++) bits[i] = raw[order[i]];
}

int decode(const float* soft, Byte* frame, bool tiny) {
    float pairs[coded], metric[64] = {}, next[64];
    unsigned long long path[coded/2];
    for (int i=0; i<coded; i++) pairs[order[i]] = soft[i];
    for (int i=1; i<64; i++) metric[i] = -1e20f;
    for (int i=0; i<coded/2; i++) {
        unsigned long long choices = 0;
        for (int s=0; s<64; s++) {
            // The high bit of the register participates in both polynomials.
            const float dot = (1-2*parity(s & 0171))*pairs[2*i] +
                              (1-2*parity(s & 0133))*pairs[2*i+1];
            const float low = metric[s >> 1]+dot, high = metric[32+(s >> 1)]-dot;
            if (high > low) choices |= 1ULL << s;
            next[s] = high > low ? high : low;
        }
        path[i] = choices;
        for (int j=0; j<64; j++) metric[j] = next[j];
    }
    for (int i=0; i<bytes; i++) frame[i] = 0;
    int state = 0;
    for (int i=coded/2-1; i>=0; i--) {
        if (i < 384) frame[i >> 3] |= (state & 1) << (7 - (i&7));
        state = (state >> 1) | (((path[i] >> state) & 1) << 5);
    }
    Byte recovered[coded];
    encode(frame, recovered);
    int matched = 0;
    for (int i=0; i<coded; i++) if (!tiny || order[i]<tinyCoded)
        matched += int((soft[i] < 0) == bool(recovered[i]));
    const int n=tiny?tinyCoded:coded;
    return (matched*100 + n/2) / n;
}
} // namespace mayak
