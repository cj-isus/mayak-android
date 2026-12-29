package app.mayak.transfer;

import static app.mayak.transfer.Design.*;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Switch;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Common controls for the sound settings and the measurement panel. */
final class SoundWidgets {
    static final int ACCENT = Channel.SOUND.color, LILAC = 0xff332d48;
    final Design ui;

    SoundWidgets(Design ui) { this.ui = ui; }

    static void enter(View view, int travel) {
        view.animate().cancel();
        boolean motion = ValueAnimator.areAnimatorsEnabled();
        view.setTranslationX(motion ? travel : 0);
        view.setAlpha(motion ? .68f : 1f);
        if (motion) view.animate().alpha(1).translationX(0).setDuration(165)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    TextView title(String value) { return ui.text(value, 16, INK, true); }
    TextView note(String value) { return ui.text(value, 13, MUTED, false); }

    LinearLayout group(LinearLayout body) {
        LinearLayout group = ui.tile(PANEL, LINE, 18);
        ui.add(body, group, 10);
        return group;
    }

    void separator(LinearLayout body) {
        View divider = new View(ui.context);
        divider.setBackgroundColor(LINE);
        ui.addFixed(body, divider, 1, 12);
    }

    void cell(LinearLayout row, View view, float weight, int gap) {
        var lp = new LinearLayout.LayoutParams(0, -2, weight);
        lp.leftMargin = ui.dp(gap);
        row.addView(view, lp);
    }

    Switch check(LinearLayout body, String label, boolean checked, String help, Runnable change) {
        // Keep native dragging, keyboard controls and accessibility, and make the whole row tappable.
        Switch view = new Switch(ui.context);
        view.setText(label);
        view.setShowText(false);
        view.setSwitchPadding(ui.dp(10));
        view.setSwitchMinWidth(ui.dp(44));
        view.setSplitTrack(false);
        int[][] states = {{android.R.attr.state_checked}, {}};
        var track = ui.card(INK, 0, 14);
        track.setSize(ui.dp(44),ui.dp(24));
        view.setTrackDrawable(track);
        view.setTrackTintList(new ColorStateList(states, new int[]{ACCENT, 0xff46585e}));
        // A centered layer leaves a 3 dp rim at both ends, including on Android's optical inset layout.
        var space = ui.card(Color.TRANSPARENT,0,12);
        space.setSize(ui.dp(24),ui.dp(24));
        var knob = new LayerDrawable(new Drawable[]{space,ui.card(INK,0,9)});
        knob.setLayerSize(1,ui.dp(18),ui.dp(18));
        knob.setLayerGravity(1,Gravity.CENTER);
        view.setThumbDrawable(knob);
        view.setThumbTintList(new ColorStateList(states, new int[]{0xff2b2240,INK}));
        view.setTextColor(INK);
        view.setTextSize(15);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setBackground(ui.ripple(ui.card(Color.TRANSPARENT,0,10),10));
        view.setSoundEffectsEnabled(false);
        view.setMinHeight(ui.dp(48));
        view.setChecked(checked);
        ui.inset(view,0,6);
        view.setOnCheckedChangeListener((v, value) -> change.run());
        ui.add(body, view, 0);
        if (!help.isEmpty()) ui.add(body, note(help), 0);
        return view;
    }

    /** Equal cells when they fit. Share spare width before letting a label split mid-word. */
    private final class ChoiceRow extends LinearLayout {
        private final int[] widths;
        ChoiceRow(int count) {
            super(ui.context);
            widths = new int[count];
            setGravity(Gravity.CENTER_VERTICAL);
        }

        void append(TextView button) {
            int i = getChildCount();
            float longest = 0;
            for (String word : button.getText().toString().split(" "))
                longest = Math.max(longest, button.getPaint().measureText(word));
            widths[i] = Math.max(ui.dp(48), (int) Math.ceil(longest)
                    + button.getPaddingLeft() + button.getPaddingRight() + ui.dp(1));
            cell(this, button, 1, 0);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int count = getChildCount(), gap = ui.dp(2);
            int available = MeasureSpec.getSize(widthSpec) - gap * (count - 1);
            int total = 0, largest = 0;
            for (int i = 0; i < count; i++) {
                total += widths[i];
                largest = Math.max(largest, widths[i]);
            }
            boolean stacked = total > available;
            boolean equal = largest * count <= available;
            setOrientation(stacked ? VERTICAL : HORIZONTAL);
            for (int i = 0; i < count; i++) {
                LayoutParams lp = (LayoutParams) getChildAt(i).getLayoutParams();
                lp.width = stacked ? LayoutParams.MATCH_PARENT : equal ? 0 : widths[i];
                lp.weight = stacked ? 0 : 1;
                lp.leftMargin = i == 0 || stacked ? 0 : gap;
                lp.topMargin = i == 0 || !stacked ? 0 : gap;
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    /** Single selection with a visible and accessible selected state, also on compact screens. */
    final class Choices {
        final LinearLayout layout = ui.col();
        final TextView[] buttons;
        private int index = -2;
        private final IntConsumer change;
        private boolean subnav;

        Choices(String[] labels, int cols, int selected, IntConsumer change) {
            this(labels, cols, selected, 44, change);
        }

        Choices(String[] labels, int cols, int selected, int gutter, IntConsumer change) {
            this.change = change;
            buttons = new TextView[labels.length];
            layout.setBackground(ui.card(0xff101c20, LINE, 15));
            ui.inset(layout, 3, 3);
            ChoiceRow row = null;
            var config = ui.context.getResources().getConfiguration();
            boolean bigText = config.fontScale > 1.35f;
            int size = bigText ? 12 : 13;
            if (cols == 4 && labels.length == 4) {
                // Preflight the two four-way switches. A 2×2 grid keeps all options reachable.
                TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
                paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
                paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                        size, ui.context.getResources().getDisplayMetrics()));
                float needed = ui.dp(12);
                for (String label : labels) needed += Math.max(ui.dp(48), paint.measureText(label) + ui.dp(8));
                if (needed > ui.dp(Math.min(500, config.screenWidthDp) - gutter)) cols = 2;
            }
            for (int i = 0; i < labels.length; i++) {
                if (i % cols == 0) { row = new ChoiceRow(cols); ui.add(layout, row, i > 0 ? 2 : 0); }
                int position = i;
                TextView b = ui.button(labels[i], MUTED, Color.TRANSPARENT, () -> choose(position));
                b.setMinHeight(ui.dp(48));
                b.setTextSize(size);
                b.setSoundEffectsEnabled(false);
                ui.inset(b, 3, 5);
                row.append(b);
                buttons[i] = b;
            }
            mark(selected);
        }
        void asSubnavigation() {
            subnav = true;
            layout.setBackground(null);
            ui.inset(layout, 0, 0);
            for (int j = 0; j < buttons.length; j++) decorate(buttons[j], j == index);
        }
        private void decorate(TextView b, boolean on) {
            b.setSelected(on);
            b.setTextColor(on ? subnav ? MINT : NIGHT : MUTED);
            b.setBackground(ui.ripple(ui.card(on && !subnav ? ACCENT : Color.TRANSPARENT, 0, 12), 12));
            if (subnav && on) {
                var line = new LayerDrawable(new Drawable[]{ui.card(MINT,0,2)});
                line.setLayerSize(0, ui.dp(26), ui.dp(3));
                line.setLayerGravity(0, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
                b.setForeground(line);
            } else b.setForeground(null);
        }
        int index() { return index; }
        void choose(int i) {
            if (i != index) { mark(i); change.accept(i); }
        }
        void mark(int i) {
            if (index == i) return;
            boolean animate = index >= 0 && i >= 0 && buttons[i].isShown() && ValueAnimator.areAnimatorsEnabled();
            index = i;
            for (int j = 0; j < buttons.length; j++) {
                boolean on = j == i;
                TextView b = buttons[j];
                decorate(b, on);
                b.animate().cancel();
                b.setScaleX(on && animate ? .94f : 1);
                b.setScaleY(on && animate ? .94f : 1);
                if (on && animate) b.animate().scaleX(1).scaleY(1).setDuration(165)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
        }
    }

    final class Slider {
        private final SeekBar bar;
        private final TextView number, less, more;
        private final int min, step;
        private final String label, unit;

        Slider(LinearLayout parent, String label, String unit, int min, int max, int step,
               int initial, String description, Runnable changed) {
            this.min = min;
            this.step = step;
            this.label = label;
            this.unit = unit;
            var line = ui.row();
            cell(line, ui.text(label, 15, INK, true), 1, 0);
            number = ui.text("", 14, ACCENT, true);
            number.setGravity(Gravity.CENTER);
            number.setBackground(ui.card(LILAC, 0, 9));
            number.setMinWidth(ui.dp(52));
            ui.inset(number, 8, 4);
            line.addView(number);
            ui.add(parent, line, 5);
            bar = new SeekBar(ui.context);
            bar.setMax((max - min) / step);
            bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
            bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
            less = stepButton(-1);
            more = stepButton(1);
            set(initial);
            render();
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar view) {}
                public void onStopTrackingTouch(SeekBar view) {}
                public void onProgressChanged(SeekBar view, int index, boolean user) {
                    render();
                    changed.run();
                }
            });
            var controls = ui.row();
            controls.addView(less, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
            controls.addView(bar, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
            controls.addView(more, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
            ui.add(parent, controls, 4);
            if (!description.isEmpty()) ui.add(parent, note(description), 0);
        }

        private TextView stepButton(int delta) {
            var button = ui.button(delta < 0 ? "−" : "+", ACCENT, Color.TRANSPARENT,
                    () -> bar.setProgress(bar.getProgress() + delta));
            button.setSoundEffectsEnabled(false);
            button.setContentDescription((delta < 0 ? "Уменьшить" : "Увеличить") + " · " + label);
            button.setTextSize(19);
            ui.inset(button, 0, 0);
            return button;
        }

        int value() { return min + bar.getProgress() * step; }
        void set(int value) { bar.setProgress((value - min) / step); }
        private void render() {
            String value = value() + (unit.isEmpty() ? "" : " " + unit);
            number.setText(value);
            bar.setContentDescription(label + ", " + value);
            less.setEnabled(bar.getProgress() > 0);
            more.setEnabled(bar.getProgress() < bar.getMax());
            less.setAlpha(less.isEnabled() ? 1f : .32f);
            more.setAlpha(more.isEnabled() ? 1f : .32f);
        }
    }
}
