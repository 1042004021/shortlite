package dev.minis.shortlite.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;

import java.util.Locale;

import dev.minis.shortlite.R;
import dev.minis.shortlite.data.AppLog;

/** 轻量 UI 工具：尺寸、格式化、进入动画和按压缩放。 */
public final class Ui {

    private Ui() {
    }

    public static int dp(Context context, float value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static String count(long value) {
        if (value >= 100_000_000L) {
            double v = value / 100_000_000.0;
            return (v >= 10 ? String.format(Locale.US, "%.0f", v) : String.format(Locale.US, "%.1f", v)) + "亿";
        }
        if (value >= 10_000L) {
            double v = value / 10_000.0;
            return (v >= 10 ? String.format(Locale.US, "%.0f", v) : String.format(Locale.US, "%.1f", v)) + "万";
        }
        return String.valueOf(value);
    }

    public static String duration(long seconds) {
        long s = Math.max(0, seconds);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%02d:%02d", m, sec);
    }

    public static void toast(Context context, String text) {
        if (context == null || text == null) return;
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }

    public static void fadeInUp(View view, long delayMs) {
        if (view == null) return;
        view.setAlpha(0f);
        view.setTranslationY(dp(view.getContext(), 12));
        view.animate().alpha(1f).translationY(0f)
                .setStartDelay(delayMs).setDuration(280).start();
    }

    public static void fadeIn(View view, long delayMs) {
        if (view == null) return;
        view.setAlpha(0f);
        view.animate().alpha(1f).setStartDelay(delayMs).setDuration(240).start();
    }

    public static void popIn(View view) {
        if (view == null) return;
        view.setAlpha(0f);
        view.setScaleX(0.86f);
        view.setScaleY(0.86f);
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
    }

    /** 按压缩放反馈，不拦截点击。 */
    public static void pressScale(final View view) {
        if (view == null) return;
        view.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
    }

    public static void tint(ImageView imageView, int color) {
        if (imageView != null) imageView.setColorFilter(color);
    }

    public static int color(Context context, int colorRes) {
        return ContextCompat.getColor(context, colorRes);
    }

    /** Glide 加载失败时把原因（已脱敏）写入运行日志，方便排查封面问题。 */
    public static RequestListener<Drawable> logImageFailures(final String what) {
        return new RequestListener<Drawable>() {
            @Override
            public boolean onLoadFailed(GlideException e, Object model, Target<Drawable> target,
                                        boolean isFirstResource) {
                AppLog.w("图片", what + " 加载失败：" + (e == null ? "未知原因" : e.getMessage()));
                return false;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target,
                                           DataSource dataSource, boolean isFirstResource) {
                return false;
            }
        };
    }

    public static Drawable pill(Context context, int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, 999));
        return drawable;
    }

    public static Drawable rounded(Context context, int color, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }
}
