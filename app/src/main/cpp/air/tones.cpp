#include "receive.h"

namespace mayak {
namespace {
// Partial order statistic for the noise floor of 195 tones and soft limiter.
float percentile(float* x, int length, int k) {
    int lo = 0, hi = length-1;
    while (lo < hi) {
        float pivot = x[(lo+hi)/2];
        int i = lo, j = hi;
        while (i<=j) {
            while (x[i]<pivot) i++;
            while (x[j]>pivot) j--;
            if (i<=j) {
                float v=x[i]; x[i]=x[j]; x[j]=v;
                i++; j--;
            }
        }
        if (k<=j) hi=j;
        else if (k>=i) lo=i;
        else break;
    }
    return x[k];
}
} // namespace

void Channel::readTones(float* soft) {
    const int n=tiny?tinyCoded:coded, count=n/4;
    constexpr int window=fft/16;
    float power[coded/4][16], work[coded];
    IQ reference[16][window];
    // All sixteen frequencies differ by an integer multiple of one DFT bin.
    // At a lag of one DFT window their phase changes are identical modulo
    // 2*pi. The half-bin centre contributes a minus sign. Estimate drift
    // without deciding any data, then refine timing using the corrected grid.
    for (int pass=0; pass<2; pass++) {
        const double ratio=1./(1.+offset/center(mode));
        IQ drift={};
        for (int k=0; k<count; k++) {
            unsigned base=pos+unsigned((2*sweepN+k*(period/16))*ratio+.5);
            IQ corr={};
            float energy=0;
            for (int i=12; i<=18; i++) {
                IQ a=at(base+i), b=at(base+i+window);
                energy+=a.power()+b.power();
                corr=corr-a.conj()*b;
            }
            drift=drift+corr*(1.f/(energy+1e-12f));
        }
        if (drift.power()>36) offset=drift.phase()*float(rate/(fft*tau));
    }
    const double adjust = 1./(1.+offset/center(mode));
    for (int f=0; f<16; f++) {
        IQ osc = {1,0}, spin = wave(-tau*((f-7.5)/window + offset*16/rate));
        for (int i=0; i<window; i++) {
            reference[f][i] = osc;
            osc = osc*spin;
        }
    }
    for (int k=0; k<count; k++) {
        unsigned begin = pos + unsigned((2*sweepN + 25 + k*(period/16))*adjust+.5);
        for (int f=0; f<16; f++) {
            IQ a = {};
            for (int i=0; i<window; i++) a = a + at(begin+i)*reference[f][i];
            power[k][f] = root(a.power());
        }
    }
    // A fan or a switching supply may impose the same narrow line on every
    // observation. Remove its median amplitude before making decisions.
    for (int f=0; f<16; f++) {
        for (int k=0; k<count; k++) work[k] = power[k][f];
        float baseline = percentile(work,count,count/2);
        for (int k=0; k<count; k++) power[k][f] = power[k][f]>baseline ? power[k][f]-baseline : 0;
    }
    for (int k=0; k<count; k++) {
        for (int bit=0; bit<4; bit++) {
            float best[2] = {};
            for (int f=0; f<16; f++) {
                float& mx = best[(f >> (3-bit)) & 1];
                if (power[k][f]>mx) mx = power[k][f];
            }
            soft[4*k+bit] = best[0]-best[1];
            work[4*k+bit] = absf(best[0]-best[1]);
        }
    }
    float bound = percentile(work,n,3*n/4)+1e-12f;
    for (int i=0; i<n; i++) soft[i] = clip(soft[i]/bound,1.f);
}
} // namespace mayak
