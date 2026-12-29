package app.mayak.transfer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;
import java.util.Locale;

/** Frequency on the horizontal axis, microphone or transmitter magnitude (dBFS) on the vertical axis. */
final class ChatSignalView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path(), fill = new Path();
    private final float dp, sp;
    private static final int HISTORY_ROWS = 32;
    private static final int HIGH_START = 384;
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final Typeface HEADING = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface NUMBER = Typeface.create("sans-serif", Typeface.BOLD);
    private final Bitmap history = Bitmap.createBitmap(ChatSpectrum.HALF, HISTORY_ROWS, Bitmap.Config.ARGB_8888);
    private final int[] row = new int[ChatSpectrum.HALF], colors = new int[81];
    private final Paint pixels = new Paint();
    private final Rect historySource = new Rect();
    private final RectF historyTarget = new RectF();
    private int nextRow;
    private boolean zoom = true, transmitting, active, folded;
    private int bandIndex = -2;
    private String range = "";
    private ChatSpectrum.Frame current, previous;
    private String source = "МИКРОФОН", peakLabel = "—", levelLabel = "";
    private int peakBin = -1, peakDb;
    private long announced;
    private LinearGradient wash;
    ChatSignalView(Context context) {
        super(context);
        dp=getResources().getDisplayMetrics().density;
        sp=getResources().getDisplayMetrics().scaledDensity;
        setId(R.id.chat_spectrum);
        setFocusable(true);
        setSoundEffectsEnabled(false);
        setOnClickListener(v -> setZoom(!zoom));
        Design ui = new Design(context);
        setBackground(ui.surface(0xff172d31,0xff122126,0xff34494c,18));
        setForeground(ui.ripple(ui.card(android.graphics.Color.TRANSPARENT, 0, 14), 14));
        setTooltipText("Переключить шкалу 0–24 / 18–24 кГц");
        resetHistory();
        describe();
    }
    void profile(SoundProfile profile, boolean highBand) {
        int next = profile == SoundProfile.QUIET ? 0 : profile == SoundProfile.ULTRA ? (highBand ? 2 : 1) : -1;
        if (next != bandIndex) setZoom(profile.fixedBand());
        bandIndex = next;
        range = profile.fixedBand() ? profile.bandLabel(highBand) : "Слышимые тоны";
        describe();
        invalidate();
    }

    void folded(boolean value) {
        folded = value;
        invalidate();
    }
    private void setZoom(boolean upperBand) {
        if (zoom == upperBand) return;
        zoom = upperBand;
        updatePeak();
        describe();
        invalidate();
    }
    void mode(boolean active, boolean transmitting) {
        if(this.active==active && this.transmitting==transmitting) return;
        this.active=active; this.transmitting=transmitting;
        source=transmitting ? "ПЕРЕДАТЧИК" : "МИКРОФОН";
        current=previous=null; updatePeak();
        resetHistory();
        gradient(); describe(); invalidate();
    }
    void frame(ChatSpectrum.Frame f) {
        if(!active) return;
        previous=ValueAnimator.areAnimatorsEnabled() ? current : null;
        current=f; updatePeak();
        for (int bin = 0; bin < row.length; bin++) {
            int level = Math.max(0, Math.min(80, Math.round(f.db()[bin] + 90)));
            row[bin] = colors[level];
        }
        history.setPixels(row, 0, row.length, 0, nextRow, row.length, 1);
        nextRow = (nextRow + 1) % HISTORY_ROWS;
        long now=SystemClock.uptimeMillis();
        if(now-announced>=1000) { describe(); announced=now; }
        postInvalidateOnAnimation();
    }
    private void updatePeak() {
        int bin=current==null ? -1 : zoom ? current.upperPeak() : current.widePeak();
        if (bin < 0) {
            peakLabel = current == null ? "—" : "Фон";
            levelLabel = "";
        } else {
            int db = Math.round(current.db()[bin]);
            if (bin != peakBin) peakLabel = String.format(RU, "%.2f кГц", bin * ChatSpectrum.HZ / 1000);
            if (peakBin < 0 || db != peakDb) levelLabel = db + " dBFS";
            peakDb = db;
        }
        peakBin = bin;
    }
    private void describe() {
        String reading = current == null ? "нет данных" : peakBin < 0 ? "фоновый шум"
                : "пик " + peakLabel + ", " + levelLabel;
        setContentDescription(source+", "+(zoom ? "18–24" : "0–24")+" кГц, "+reading
                +(range.isEmpty() ? "" : ". " + (bandIndex < 0 ? "" : "Полоса отправки ") + range)
                +". Нажмите для смены шкалы");
    }
    @Override public CharSequence getAccessibilityClassName() { return android.widget.Button.class.getName(); }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) { gradient(); }
    private int accent() { return transmitting ? Channel.SOUND.color : Design.MINT; }
    private void resetHistory() {
        int floor = 0xff132329;
        for (int i = 0; i < colors.length; i++) {
            float t = (float)Math.pow(i / 80f, .8);
            colors[i] = androidx.core.graphics.ColorUtils.blendARGB(floor, accent(), t);
        }
        nextRow = 0;
        history.eraseColor(floor);
    }
    private void gradient() {
        wash=new LinearGradient(0,20*dp,0,Math.max(21*dp,getHeight()-14*dp),
                (accent() & 0xffffff)|0x99000000,(accent() & 0xffffff)|0x11000000,Shader.TileMode.CLAMP);
    }
    private void text(Canvas c,String s,float x,float y,int color,float size,Paint.Align align) {
        p.setColor(color); p.setTextSize(size*sp); p.setTextAlign(align); c.drawText(s,x,y,p);
    }
    @Override protected void onDraw(Canvas c) {
        float w=getWidth(), h=getHeight(), left=12*dp, right=w-left;
        float heading = (folded ? h/2 : 19*dp) + 4*sp, top = heading + 8*dp;
        float labelBaseline = h - 6*dp, historyBottom = labelBaseline - 10*sp - 4*dp;
        float historyTop = historyBottom - 12*dp, base = historyTop - 4*dp;
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(NUMBER);
        float peakEnd = w - 46*dp;
        text(c,peakLabel,peakEnd,heading,Design.INK,13,Paint.Align.RIGHT);
        float levelEnd = peakEnd - p.measureText(peakLabel) - 9*dp;
        float xLabel = left;
        p.setTypeface(HEADING);
        p.setTextSize(10*sp);
        boolean hasRange = !range.isEmpty() && p.measureText(range) + left < levelEnd;
        float rangeWidth = hasRange ? p.measureText(range) + 8*dp : 0;
        if (xLabel + p.measureText(source) + rangeWidth <= levelEnd) {
            text(c,source,xLabel,heading,active ? accent() : Design.MUTED,10,Paint.Align.LEFT);
            xLabel += p.measureText(source) + 8*dp;
        }
        if (hasRange) {
            text(c,range,xLabel,heading,bandIndex < 0 ? Design.GOLD : Channel.SOUND.color,10,Paint.Align.LEFT);
            xLabel += p.measureText(range);
        }
        p.setTextSize(10*sp);
        boolean levelFits = levelEnd - p.measureText(levelLabel) > xLabel + 8*dp;
        if (levelFits)
            text(c,levelLabel,levelEnd,heading,Design.MUTED,10,Paint.Align.RIGHT);
        if (folded || base < top + 8*dp) return;
        p.setTypeface(Typeface.DEFAULT);
        // A shaded band is the selected transmitter range. The trace and peak use measured samples only.
        if (bandIndex >= 0) {
            float start = zoom ? 18000 : 0;
            float scale = (right-left)/(24000-start);
            float x = left + ((float) ChatDiagnostics.startHz(bandIndex) - start)*scale;
            float end = x + 15 * ChatSpectrum.HZ * scale;
            p.setColor(0x24cab7ff);
            c.drawRoundRect(x, top, end, base, 3*dp, 3*dp, p);
            p.setColor(0xffcbb6ff);
            c.drawRoundRect(x, top, end, top+1.6f*dp, dp, dp, p);
        }
        for(int i=0;i<=3;i++){
            float x=left+(right-left)*i/3;
            p.setColor(0xff34474a); p.setStrokeWidth(dp*.65f); c.drawLine(x,top,x,base,p);
        }
        p.setColor(0xff304146); c.drawLine(left,base,right,base,p);
        c.drawLine(left,(top+base)*.5f,right,(top+base)*.5f,p);
        text(c,zoom?"18":"0",left,labelBaseline,Design.MUTED,11,Paint.Align.LEFT);
        if ((right-left)/3 > 48*sp) {
            text(c,zoom?"20":"8",left+(right-left)/3,labelBaseline,Design.MUTED,11,Paint.Align.CENTER);
            text(c,zoom?"22":"16",left+2*(right-left)/3,labelBaseline,Design.MUTED,11,Paint.Align.CENTER);
        }
        text(c,"24 кГц ⇄",right,labelBaseline,Design.MUTED,11,Paint.Align.RIGHT);
        if(previous!=null) drawTrace(c,previous,left,right,top,base,true);
        if(current!=null) drawTrace(c,current,left,right,top,base,false);
        if (!levelFits && !levelLabel.isEmpty()) {
            boolean low = peakBin < (zoom ? 448 : 256);
            text(c,levelLabel,low ? right : left,top+9*sp,Design.INK,10,low ? Paint.Align.RIGHT : Paint.Align.LEFT);
        }
        // Recent spectra stack vertically. The newest slice is always at the bottom.
        float split = historyTop + (historyBottom-historyTop)*(HISTORY_ROWS-nextRow)/HISTORY_ROWS;
        drawHistory(c, left, right, historyTop, split, nextRow, HISTORY_ROWS);
        if (nextRow != 0) drawHistory(c, left, right, split, historyBottom, 0, nextRow);
    }
    private void drawHistory(Canvas c, float left, float right, float top, float bottom, int from, int to) {
        historySource.set(zoom ? HIGH_START : 0, from, ChatSpectrum.HALF, to);
        historyTarget.set(left, top, right, bottom);
        c.drawBitmap(history, historySource, historyTarget, pixels);
    }
    private void drawTrace(Canvas c,ChatSpectrum.Frame f,float l,float r,float top,float base,boolean trail) {
        int low=zoom?HIGH_START:0, bins=ChatSpectrum.HALF-low;
        int columns=Math.min(bins,Math.max(2,(int)((r-l)/(2*dp))));
        line.rewind(); fill.rewind(); fill.moveTo(l,base);
        for(int i=0;i<columns;i++){
            float level=-120;
            for(int k=low+i*bins/columns;k<low+(i+1)*bins/columns;k++) level=Math.max(level,f.db()[k]);
            float x=l+(r-l)*i/(columns-1f), y=height(level,top,base);
            if(i==0) line.moveTo(x,y); else line.lineTo(x,y);
            fill.lineTo(x,y);
        }
        if(!trail) {
            fill.lineTo(r,base); fill.close(); p.setColor(0xffffffff); p.setShader(wash);
            c.drawPath(fill,p); p.setShader(null);
        }
        p.setColor((accent()&0xffffff)|(trail ? 0x44000000 : 0xff000000));
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth((trail?1:1.45f)*dp); c.drawPath(line,p);
        p.setStyle(Paint.Style.FILL);
        int peak=zoom ? f.upperPeak() : f.widePeak();
        if(!trail && peak>=low) {
            float x=l+(r-l)*(peak-low)/bins,y=height(f.db()[peak],top,base);
            p.setColor((accent()&0xffffff)|0x44000000); c.drawCircle(x,y,4.8f*dp,p);
            p.setColor(accent()); c.drawCircle(x,y,2.1f*dp,p);
        }
    }
    private float height(float db,float top,float base) {
        return base-(base-top)*Math.max(0,Math.min(1,(db+90)/80));
    }
}
