package dev.minis.shortlite.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

import dev.minis.shortlite.R;

/** 双列卡片骨架屏：呼吸式渐变扫光，无第三方依赖。 */
public final class SkeletonView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Matrix matrix = new Matrix();
    private ValueAnimator animator;
    private float progress;
    private LinearGradient gradient;

    public SkeletonView(Context context) {
        super(context);
    }

    public SkeletonView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public SkeletonView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    private void ensureAnimator() {
        if (animator != null) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1300);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            invalidate();
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureAnimator();
        if (animator != null && !animator.isStarted()) animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        if (w <= 0) return;
        int pad = Ui.dp(getContext(), 10);
        int gap = Ui.dp(getContext(), 12);
        int cardW = (w - pad * 2 - gap) / 2;
        int coverH = Ui.dp(getContext(), 190);
        int radius = Ui.dp(getContext(), 16);
        int textH = Ui.dp(getContext(), 12);

        if (gradient == null) {
            int base = Ui.color(getContext(), R.color.skeleton);
            int hi = Ui.color(getContext(), R.color.skeleton_hi);
            gradient = new LinearGradient(0, 0, w * 0.55f, 0, new int[]{base, hi, base},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
        float shift = (progress * 2f - 1f) * w;
        matrix.setTranslate(shift, 0);
        gradient.setLocalMatrix(matrix);
        paint.setShader(gradient);

        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 2; col++) {
                int left = pad + col * (cardW + gap);
                int top = pad + row * (coverH + Ui.dp(getContext(), 66) + gap);
                rect.set(left, top, left + cardW, top + coverH);
                canvas.drawRoundRect(rect, radius, radius, paint);

                rect.set(left + Ui.dp(getContext(), 10), top + coverH + Ui.dp(getContext(), 10),
                        left + cardW - Ui.dp(getContext(), 26),
                        top + coverH + Ui.dp(getContext(), 10) + textH);
                canvas.drawRoundRect(rect, textH / 2f, textH / 2f, paint);

                rect.set(left + Ui.dp(getContext(), 10),
                        top + coverH + Ui.dp(getContext(), 30),
                        left + cardW - Ui.dp(getContext(), 60),
                        top + coverH + Ui.dp(getContext(), 30) + textH - Ui.dp(getContext(), 3));
                canvas.drawRoundRect(rect, textH / 2f, textH / 2f, paint);
            }
        }
    }
}
