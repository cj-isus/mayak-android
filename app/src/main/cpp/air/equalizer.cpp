#include "receive.h"
#include "sequence.h"

namespace mayak {
namespace {
// At 1500 symbols/s this covers ~17 ms of reflections on either side.
constexpr int taps = 105;
constexpr int half = taps-1;
constexpr int padding = half + 8;
constexpr int span = 4*symbols + padding*2;

// The regularized normal equations are Hermitian positive definite. Store
// just their lower triangle, then use an in-place Cholesky solve.
void estimate(const IQ* data, IQ* h, bool tiny) {
    IQ gram[taps][taps] = {};
    for (int i=19; i<179; i++) {
        const IQ* row = data + i*4 - half;
        IQ target = unrotate({float(training[i%96]*(tiny && (i&1)?-1:1)),0},i).conj();
        for (int a=0; a<taps; a++) {
            IQ c = row[2*a].conj();
            h[a] = h[a] + c*target;
            for (int b=0; b<=a; b++) gram[a][b] = gram[a][b] + c*row[2*b];
        }
    }
    float trace = 0;
    for (int i=0; i<taps; i++) trace += gram[i][i].x;
    const float noise = trace*(.18f/taps) + 1e-14f;
    for (int i=0; i<taps; i++) {
        for (int j=0; j<=i; j++) {
            IQ sum = gram[i][j];
            for (int k=0; k<j; k++) sum = sum - gram[i][k]*gram[j][k].conj();
            if (i == j) gram[i][j] = {1.f/root((sum.x>0 ? sum.x : 0)+noise),0};
            else gram[i][j] = sum*gram[j][j].x;
        }
        for (int j=0; j<i; j++) h[i] = h[i] - gram[i][j]*h[j];
        h[i] = h[i]*gram[i][i].x;
    }
    for (int i=taps-1; i>=0; i--) {
        for (int j=i+1; j<taps; j++) h[i] = h[i] - gram[j][i].conj()*h[j];
        h[i] = h[i]*gram[i][i].x;
    }
}
} // namespace

void Channel::demodulate(float* soft) const {
    const int size=tiny?tinySymbols:symbols, blocks=tiny?9:13;
    IQ scratch[span] = {}, h[taps] = {}, estimates[symbols];
    IQ* data = scratch + padding;
    const double adjust = 1./(1.+offset/center(mode));
    const double angle = -tau*offset*decimation/rate*adjust;
    IQ osc = {1,0}, spin = wave(angle);
    // Difference in sampling clocks (or constant radial velocity) shifts
    // both the carrier frequency and the symbol clock. Correct both.
    for (int i=0; i<4*size; i++) {
        double clock = i*adjust;
        unsigned index = unsigned(clock);
        float frac = float(clock-index);
        IQ a = at(pos+index), b = at(pos+index+1);
        data[i] = (a*(1-frac)+b*frac)*osc;
        osc = osc*spin;
    }
    estimate(data,h,tiny);
    for (int i=192; i<size; i++) {
        IQ sum = {};
        for (int j=0; j<taps; j++) sum = sum + data[i*4-half+j*2]*h[j];
        estimates[i] = unrotate(sum,i);
    }
    float phases[13];
    for (int k=0; k<blocks; k++) {
        IQ ref = {};
        for (int j=0; j<12; j++) ref = ref + estimates[192+k*72+j]*float(pilots[k*12+j]);
        float phase = ref.phase();
        if (k) {
            while (phase-phases[k-1] > pi) phase -= tau;
            while (phase-phases[k-1] < -pi) phase += tau;
        }
        phases[k] = phase;
    }
    // Smooth noisy pilot measurements *after* unwrapping. Without this a
    // single reflection on one 12-symbol pilot rotates two whole data blocks.
    float smooth[13];
    for (int k=0; k<blocks; k++) {
        float weight=0, angleSum=0;
        for (int j=0; j<blocks; j++) {
            double distance=(k-j)/1.6;
            float w=float(exp(-.5*distance*distance));
            weight+=w;
            angleSum+=phases[j]*w;
        }
        smooth[k]=angleSum/weight;
    }
    for (int k=0; k<blocks; k++) {
        float delta = k<blocks-1 ? (smooth[k+1]-smooth[k])/72 : 0;
        IQ correction = wave(-smooth[k]-6.5*delta), change = wave(-delta);
        for (int j=0; j<60; j++) {
            soft[k*60+j] = clip((estimates[204+k*72+j]*correction).x,1.3f);
            correction = correction*change;
        }
    }
}
} // namespace mayak
