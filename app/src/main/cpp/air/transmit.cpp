#include "dsp.h"
#include "sequence.h"

namespace mayak {
namespace {
constexpr double peak = 0.18 * 32768;
double fade(int i, int length) {
    return i >= length ? 1 : .5 - .5*cos(pi*i/(length-1));
}
short quantize(double x) {
    const double s = x*peak;
    return short(s + (s >= 0 ? .5 : -.5));
}
bool shortened(const Byte* wire) {
    if (!wire || (wire[0]==255 && wire[1]>=240)) return false;
    for (int i=tinyBytes; i<bytes; i++) if (wire[i]) return false;
    return true;
}
void fsk(const Byte* bits, int mode, bool tiny, short* out) {
    const int count=(tiny?tinyCoded:coded)/4;
    const int first = firstBin(mode);
    const int edge = 128;
    for (int sweepIndex=0; sweepIndex<2; sweepIndex++) {
        const int dir=sweepIndex ^ int(tiny);
        for (int n=0; n<sweep; n++) {
            double bin = first + 15*(dir + (dir ? -1 : 1)*n/(2.*sweep));
            double gain = fade(n,edge)*fade(sweep-1-n,edge);
            *out++ = quantize(-sin(tau*bin*n/fft)*gain);
        }
    }
    double phase = 0;
    int prev = 0;
    for (int s=0; s<count; s++) {
        int f = first + 8*bits[4*s] + 4*bits[4*s+1] + 2*bits[4*s+2] + bits[4*s+3];
        for (int i=0; i<period; i++) {
            double bin = s && i < edge ? prev + (f-prev)*fade(i,edge) : f;
            phase += tau*bin/fft;
            if (phase > tau) phase -= tau;
            double gain = s == 0 ? fade(i,edge) : s == count-1 ? fade(period-1-i,edge) : 1.;
            *out++ = quantize(sin(phase)*gain);
        }
        prev = f;
    }
}
} // namespace

// Sum the Gaussian over each of the five contributing symbols once per
// position. This avoids filtering 72k samples for every outgoing message.
void shape(const int* signs, int count, int width, double carrier, short* output, IQ* reference) {
    double weights[64][5] = {};
    const double sigma = .44*width;
    int radius = int(4*sigma+.5);
    for (int n=0; n<width; n++) {
        double sum = 0;
        for (int k=-radius; k<=radius; k++) {
            double w = exp(-.5*k*k/(sigma*sigma));
            weights[n][(n+k+2*width)/width] += w;
            sum += w;
        }
        for (double& w : weights[n]) w /= sum;
    }
    double phase = signs[0] == 1 ? 0 : pi;
    for (int s=0; s<count; s++) {
        int slopes[5];
        for (int j=0; j<5; j++) {
            int k = s+j-2;
            if (k < 0) k = 0;
            if (k >= count) k = count-1;
            slopes[j] = signs[k]*signs[k+1];
        }
        for (int n=0; n<width; n++) {
            int i = s*width+n;
            if (reference) {
                if (n % (width/4) == 0) reference[i/(width/4)] = wave(phase);
            } else {
                const double edge = fade(i,384)*fade(count*width-i-1,384);
                output[i] = quantize(cos(phase)*edge);
            }
            double slope = 0;
            for (int j=0; j<5; j++) slope += slopes[j]*weights[n][j];
            phase += tau*carrier/rate + slope*(pi/(2*width));
            if (phase > tau) phase -= tau;
            if (phase < 0) phase += tau;
        }
    }
}

int duration(int mode, const Byte* wire) {
    if (mode < 0 || mode >= Modes) return 0;
    return burstLength(mode,shortened(wire));
}

int modulate(const Byte* wire, int mode, short* pcm) {
    if (!wire || !pcm || !duration(mode)) return 0;
    Byte bits[coded];
    encode(wire, bits);
    const bool tiny=shortened(wire);
    if (tiny) {
        // Shortening preserves all 128 tag bits. The last 16 wire bytes are
        // known zero, so their post-termination parity need not be transmitted.
        int out=0;
        for (int i=0; i<coded; i++) if (order[i]<tinyCoded) bits[out++]=bits[i];
        for (int i=tinyCoded; i<9*60; i++) bits[i]=training[i-tinyCoded]<0;
    }
    if (tones(mode)) {
        fsk(bits, mode, tiny, pcm);
    } else {
        int signs[symbols+1];
        // Alternating the signs conjugates the preamble at baseband. The
        // receiver can select its frame length before reading any payload.
        const int blocks=tiny?9:13;
        const int size=tiny?tinySymbols:symbols;
        for (int i=0; i<192; i++) signs[i] = training[i%96]*(tiny && (i&1)?-1:1);
        for (int k=0; k<blocks; k++) {
            int start = 192+72*k;
            for (int j=0; j<12; j++) signs[start+j] = pilots[k*12+j];
            for (int j=0; j<60; j++) signs[start+12+j] = 1-2*bits[k*60+j];
        }
        signs[size] = 1;
        shape(signs, size, step(mode), center(mode), pcm, nullptr);
    }
    return duration(mode,wire);
}
} // namespace mayak
