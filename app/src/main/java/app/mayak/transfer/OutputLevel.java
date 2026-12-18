package app.mayak.transfer;

/**
 * Peak as a percentage of the PCM range, independent of the OS volume.
 * Conservative starting levels, not calibrated sound pressure measurements.
 */
final class OutputLevel {
    static int choose(int volume,int max,int requested,boolean audible) {
        if(volume<=0 || max<=0) return 0;
        int automatic=volume*100<=max*20 ? 18 : volume*100<=max*35 ? 10 :
                volume*100<=max*55 ? 5 : volume*100<=max*75 ? 2 : 1;
        int level=requested>=1 && requested<=18 ? requested : automatic;
        return audible?Math.min(level,2):level;
    }
    static void apply(short[] pcm,int level) {
        if(level<0 || level>18) throw new IllegalArgumentException("Invalid level");
        if(level<18) for(int i=0;i<pcm.length;i++) pcm[i]=(short)Math.round(pcm[i]*level/18.);
    }
    private OutputLevel() {}
}
