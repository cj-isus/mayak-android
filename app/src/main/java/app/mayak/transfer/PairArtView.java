package app.mayak.transfer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Two phones illustrating the setup. The frequency monitor remains driven exclusively by PCM. */
final class PairArtView extends View {
    private static final int VIOLET = 0xffcbb5ff, MINT = 0xff8de8d0;
    private static final int[] HEIGHTS = {5, 10, 17, 7, 13, 23, 12, 6, 12, 17, 6};
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final LinearGradient left = new LinearGradient(-22,-45,22,44,0xff484060,0xff211e34,Shader.TileMode.CLAMP);
    private final LinearGradient right = new LinearGradient(-22,-45,22,44,0xff294e4c,0xff102f32,Shader.TileMode.CLAMP);
    private final LinearGradient beam = new LinearGradient(99,0,189,0,VIOLET,MINT,Shader.TileMode.CLAMP);
    private final RadialGradient haze = new RadialGradient(0,0,64,0x345fcdbe,0x005fcdbe,Shader.TileMode.CLAMP);
    private final RadialGradient violetHaze = new RadialGradient(0,0,64,0x428c61e9,0x008c61e9,Shader.TileMode.CLAMP);
    private ValueAnimator pulse;
    private float phase = 1, signalPhase = -1;
    private boolean connected, blocked, gap;

    PairArtView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    void linked(boolean value) {
        if (connected == value) return;
        connected = value;
        play();
    }

    void blocked(boolean value) {
        if (blocked == value) return;
        blocked = value;
        invalidate();
    }

    /** Decorative pulse follows playback time. It cannot run ahead of paused audio or imply delivery. */
    void playback(ChatPlayback.Position position) {
        boolean silent = position != null && position.gap();
        float next = -1;
        if (position != null && ValueAnimator.areAnimatorsEnabled()) {
            long period = SoundModem.SAMPLE_RATE * 3 / 2;
            next = silent ? 0 : (position.played() % period) / (float)period;
        }
        if (signalPhase == next && gap == silent) return;
        signalPhase = next;
        gap = silent;
        invalidate();
    }

    private void play() {
        if (pulse != null) pulse.cancel();
        phase = 1;
        invalidate();
        if (!isAttachedToWindow() || !isShown() || !ValueAnimator.areAnimatorsEnabled()) return;
        pulse = ValueAnimator.ofFloat(0, 1);
        pulse.setDuration(1550);
        pulse.setInterpolator(new LinearInterpolator());
        pulse.addUpdateListener(v -> {
            phase = (float) v.getAnimatedValue();
            invalidate();
        });
        pulse.start();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) play();
        else if (pulse != null) pulse.cancel();
    }

    @Override protected void onDetachedFromWindow() {
        if (pulse != null) pulse.cancel();
        super.onDetachedFromWindow();
    }

    private void fill(int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    private void pen(int color, float weight) {
        fill(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(weight);
    }

    private void phone(Canvas c, float x, float y, boolean first) {
        int accent = first ? VIOLET : MINT;
        c.save();
        c.translate(x, y);
        c.rotate(first ? -12 : 12);
        fill(0xff0a131c);
        c.drawRoundRect(-26,-42,26,48,11,11,p);
        fill(0xffffffff);
        p.setShader(first ? left : right);
        c.drawRoundRect(-25,-45,25,45,11,11,p);
        pen(accent,1.35f);
        c.drawRoundRect(-25,-45,25,45,11,11,p);
        pen(0x55ffffff, .7f);
        c.drawRoundRect(-22,-42,22,42,9,9,p);
        fill(0xff101b20);
        c.drawRoundRect(-7,-40,7,-36,3,3,p);
        fill(0x99ffffff);
        c.drawRoundRect(-8,37,8,38.5f,1,1,p);
        for (int i=0;i<2;i++) {
            boolean lit = (i == 0) == first;
            float offset = lit ? (first ? 2 : -2) : (first ? -3 : 3);
            float top = i*20 - 18;
            fill(lit ? accent : 0x20ffffff);
            c.drawRoundRect(-15+offset,top,15+offset,top+15,5,5,p);
            if (lit) {
                pen(0xff202535,1.65f);
                for (int n=0;n<5;n++) {
                    float d = HEIGHTS[n]*.26f, bar = offset + (n-2)*3.3f;
                    c.drawLine(bar,top+7.5f-d,bar,top+7.5f+d,p);
                }
            } else {
                pen(0x80e4eff4,1.4f);
                c.drawLine(offset-9,top+6,offset+9,top+6,p);
                c.drawLine(offset-9,top+9.5f,offset+2,top+9.5f,p);
            }
        }
        c.restore();
    }

    private void star(Canvas canvas, float x, float y, float radius, int color) {
        pen(color,1.5f);
        canvas.drawLine(x-radius,y,x+radius,y,p);
        canvas.drawLine(x,y-radius,x,y+radius,p);
    }

    @Override protected void onDraw(Canvas c) {
        float scale = Math.min(getWidth()/288f, getHeight()/132f);
        if (scale <= 0) return;
        c.save();
        c.translate((getWidth() - 288*scale)/2, (getHeight() - 132*scale)/2);
        c.scale(scale,scale);
        c.save();
        c.translate(66,66);
        fill(0xffffffff);
        p.setShader(violetHaze);
        c.drawCircle(0,0,64,p);
        c.translate(156,0);
        p.setShader(haze);
        c.drawCircle(0,0,64,p);
        c.restore();
        float drift = (float)Math.sin(phase*Math.PI)*3.5f;
        for (int n=0;n<3;n++) {
            pen(SignalArtwork.tint(n==1 ? VIOLET : MINT, 54-n*11),.85f);
            float dx = n*12 + drift, dy = n*8 + drift;
            c.drawOval(42-dx,24-dy,246+dx,108+dy,p);
        }
        star(c,33,23,3.8f,VIOLET);
        star(c,239,113,3,Design.GOLD);
        star(c,258,41,2.5f,MINT);
        fill(MINT); c.drawCircle(46,111,1.7f,p);
        fill(VIOLET); c.drawCircle(181,13,1.9f,p);
        fill(Design.GOLD); c.drawCircle(20,77,1.9f,p);
        phone(c,68,64-drift,true);
        phone(c,220,67+drift,false);
        if (blocked) {
            // A muted microphone replaces the wave until the permission is granted.
            fill(0xff362e25);
            c.drawCircle(144,66,23,p);
            pen(Design.GOLD,2.4f);
            c.drawRoundRect(139,53,149,69,5,5,p);
            c.drawArc(134,58,154,75,0,180,false,p);
            c.drawLine(144,75,144,79,p);
            c.drawLine(140,79,148,79,p);
            pen(0xff362e25,6);
            c.drawLine(132,54,156,78,p);
            pen(Design.GOLD,2.4f);
            c.drawLine(132,54,156,78,p);
        } else {
            pen(0xffffffff,3.3f);
            p.setShader(beam);
            float sweep = (signalPhase < 0 ? phase : signalPhase) * 16 - 3;
            for(int i=0;i<HEIGHTS.length;i++) {
                float lift = Math.max(0,1-Math.abs(sweep-i)/3);
                float height = gap ? 1.5f : HEIGHTS[i]*(signalPhase < 0 ? .74f + .44f*lift : .44f + .89f*lift);
                p.setAlpha(gap ? 120 : signalPhase < 0 ? 255 : (int)(145 + 110*lift));
                c.drawLine(113+i*6.2f,66-height,113+i*6.2f,66+height,p);
            }
        }
        if (connected && !blocked) {
            fill(0xff0f2022); c.drawCircle(241,89,13,p);
            fill(MINT); c.drawCircle(241,89,10,p);
            pen(0xff182b2e,1.9f);
            c.drawLine(236,89,240,93,p); c.drawLine(240,93,246,85,p);
        }
        c.restore();
    }
}
