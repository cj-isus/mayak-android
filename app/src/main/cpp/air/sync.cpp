#include "receive.h"
#include "sequence.h"
#ifdef MAYAK_TRACE
extern "C" void trace(int, int, float, float);
#endif

namespace mayak {
void Channel::init(int profile) {
    mode = profile;
    decimation = tones(mode) ? 16 : step(mode)/4;
    samples = duration(mode)/decimation;
    cursor = pos = 0;
    strength = offset = 0;
    locked = tiny = false;
    oscillator = {1,0};
    stride = wave(-tau*center(mode)*decimation/rate);
    // Mix directly in the FIR while decimating. Hann-sinc avoids folding
    // mid-band speech and the negative-frequency mirror onto the preamble.
    const double limit = .365/decimation;
    const int mid = 8*decimation;
    for (int k=-mid; k<=mid; k++) {
        const double sinc = k ? sin(tau*limit*k)/(pi*k) : 2*limit;
        const double w = .5+.5*cos(pi*k/mid);
        basis[k+mid] = wave(-tau*center(mode)*k/rate)*float(sinc*w/32768.);
    }
    for (auto& sample : history) sample = {};
    for (auto& side : matches) for (float& x : side) x = 0;
    if (tones(mode)) {
        for (int i=0; i<sweepN; i++) {
            double t = i*16.;
            reference[i] = wave(tau*7.5*t*(t/sweep-1)/fft);
        }
    } else {
        int train[97];
        for (int i=0; i<=96; i++) train[i] = training[i%96];
        shape(train, 96, step(mode), 0, nullptr, reference);
    }
}

void Channel::push(const short* input) {
    IQ y = {};
    for (int k=0; k<=16*decimation; k++) {
        y = y + basis[k]*float(input[k]);
    }
    history[cursor & (ring-1)] = y*oscillator;
    oscillator = oscillator*stride;
    if ((++cursor & 1023) == 0) oscillator = oscillator*(1.f/root(oscillator.power()));
    // A genuine lock needs a whole preamble. If a burst was interrupted, a
    // fresh stronger preamble may acquire this profile again before timeout.
    if (tones(mode)) findSweeps();
    else if (!(cursor&1)) findBurst();
}

void Channel::findBurst() {
    // All GMSK profiles have four complex samples per symbol at this point.
    // Split the delayed matched filter so the unknown phase drift cannot
    // cancel an otherwise valid preamble. Refine the offset between repeats.
    constexpr int first = 64, segment = 77, lag = 384, n = segment*4;
    const unsigned start = cursor - (first+n+lag);
    if (locked && strength>.5f && start-pos > 96 && start-pos < lag) return;
    float e1 = 0, e2 = 0;
    IQ repeat = {};
    for (int k=0; k<n; k+=4) {
        IQ a = at(start+first+k), b = at(start+first+k+lag);
        e1 += a.power();
        e2 += b.power();
        repeat = repeat + a.conj()*b;
    }
    if (e1 < 1e-12f || e2 < 1e-12f || repeat.power() < .05f*e1*e2) return;
    IQ corr[2][4] = {}, extra[2][4] = {}, adjacent = {}, alt = {};
    repeat = {};
    e1 = e2 = 0;
    float sum1 = 0, sum2 = 0, alt1 = 0, alt2 = 0;
    for (int j=0; j<4; j++) {
        IQ ca = {}, cb = {}, sa = {}, sb = {};
        for (int k=first+j*segment; k<first+(j+1)*segment; k++) {
            IQ a = at(start+k), b = at(start+k+lag);
            IQ ref = reference[k].conj();
            ca = ca + a*ref;
            cb = cb + b*ref;
            sa = sa + a*reference[k];
            sb = sb + b*reference[k];
            e1 += a.power();
            e2 += b.power();
            repeat = repeat + a.conj()*b;
        }
        if (j) adjacent = adjacent + corr[0][j-1].conj()*ca + corr[1][j-1].conj()*cb;
        if (j) alt = alt + extra[0][j-1].conj()*sa + extra[1][j-1].conj()*sb;
        extra[0][j] = sa;
        extra[1][j] = sb;
        alt1 += sa.power();
        alt2 += sb.power();
        corr[0][j] = ca;
        corr[1][j] = cb;
        sum1 += ca.power();
        sum2 += cb.power();
    }
    const bool shorter=alt1*alt2>sum1*sum2;
    const float score = root((shorter?alt1*alt2:sum1*sum2)/(e1*e2))/segment;
    if (score < .18f || repeat.power() < .065f*e1*e2) return;
    const float chipRate = float(rate)/decimation;
    const float alias = chipRate/lag;
    const float coarse = (shorter ? alt : adjacent).phase()*chipRate/(tau*segment);
    float hz = repeat.phase()*alias/tau;
    while (hz-coarse < -alias/2) hz += alias;
    while (hz-coarse > alias/2) hz -= alias;
    // Reject sidelobes of an existing lock, but allow a replacement after a
    // cancellation. Compare power normalized to the local noise and signal.
    if (locked && score <= (start-pos < lag || strength < .60f ? strength : .60f)) return;
    tiny=shorter;
    samples=burstLength(mode,tiny)/decimation;
    offset = hz;
#ifdef MAYAK_TRACE
    trace(mode, start, score, hz);
#endif
    strength = score;
    pos = start;
    locked = true;
}

void Channel::findSweeps() {
    constexpr int n = sweepN;
    unsigned start = cursor - 2*n;
    if (locked && strength>.65f && start-pos > 18 && start-pos < 2*n) return;
    IQ up = {}, down = {}, alternateUp = {}, alternateDown = {};
    float e1 = 0, e2 = 0;
    for (int i=4; i<n-4; i++) {
        IQ a = at(start+i), b = at(start+n+i);
        up = up + a*reference[i].conj();
        down = down + b*reference[i];
        alternateUp = alternateUp + b*reference[i].conj();
        alternateDown = alternateDown + a*reference[i];
        e1 += a.power();
        e2 += b.power();
    }
    const int slot = start & 31;
    matches[0][slot] = e1 > 1e-12f ? up.power()/((n-8)*e1) : 0;
    matches[1][slot] = e2 > 1e-12f ? down.power()/((n-8)*e2) : 0;
    matches[2][slot] = e1 > 1e-12f ? alternateDown.power()/((n-8)*e1) : 0;
    matches[3][slot] = e2 > 1e-12f ? alternateUp.power()/((n-8)*e2) : 0;
    for(int variant=0;variant<2;variant++) {
      const auto* side=matches+2*variant;
      if (side[0][slot] < .05f && side[1][slot] < .05f) continue;
      for (int delta=-10; delta<=10; delta++) {
        float a = side[0][(start-(delta>0 ? delta : 0)) & 31];
        float b = side[1][(start+(delta<0 ? delta : 0)) & 31];
        if (a < .05f || b < .05f) continue;
        float score = root(a*b);
        if (score < .20f || (locked && score <= (start-pos < 2*n || strength < .62f ? strength : .62f))) continue;
        tiny=variant==1;
        samples=burstLength(mode,tiny)/decimation;
        offset = (tiny?-delta:delta)*(15.f*rate/fft)/(2*n);
#ifdef MAYAK_TRACE
        trace(mode,start,score,offset);
#endif
        pos = start - ((delta > 0 ? delta : -delta)+1)/2;
        strength = score;
        locked = true;
      }
    }
}
} // namespace mayak
