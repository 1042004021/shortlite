package dev.minis.shortlite;

import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

import dev.minis.shortlite.ui.CategoryFragment;
import dev.minis.shortlite.ui.FeedFragment;
import dev.minis.shortlite.ui.MineFragment;
import dev.minis.shortlite.ui.Ui;

/** 底部三 Tab 容器；进入播放流时隐藏导航并切换为深色系统栏。 */
public final class MainActivity extends AppCompatActivity {

    private final Fragment[] fragments = new Fragment[3];
    private int selected = -1;
    private boolean feedOpen;

    private LinearLayout bottomBar;
    private LinearLayout[] tabs;
    private ImageView[] icons;
    private TextView[] labels;
    private final int[] iconRes = {R.drawable.ic_home, R.drawable.ic_grid, R.drawable.ic_person};

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bottomBar = findViewById(R.id.bottom_bar);
        tabs = new LinearLayout[]{findViewById(R.id.tab_feed), findViewById(R.id.tab_category),
                findViewById(R.id.tab_mine)};
        icons = new ImageView[]{findViewById(R.id.ic_feed), findViewById(R.id.ic_category),
                findViewById(R.id.ic_mine)};
        labels = new TextView[]{findViewById(R.id.label_feed), findViewById(R.id.label_category),
                findViewById(R.id.label_mine)};

        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            tabs[i].setOnClickListener(v -> select(index));
        }
        select(0);
        applySystemBar(false);
    }

    private Fragment create(int index) {
        if (index == 0) return FeedFragment.newInstance(3, "", "", 0);
        if (index == 1) return new CategoryFragment();
        return new MineFragment();
    }

    private void select(int index) {
        if (index == selected || feedOpen) return;
        Fragment target = fragments[index];
        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        if (target == null) {
            target = create(index);
            fragments[index] = target;
            transaction.add(R.id.container, target, "tab_" + index);
        }
        for (int i = 0; i < fragments.length; i++) {
            if (i == index) continue;
            Fragment other = fragments[i];
            if (other != null && other.isAdded()) transaction.hide(other);
        }
        transaction.show(target);
        transaction.commit();
        selected = index;
        updateTabs(index);
        if (target.getView() != null) {
            target.getView().setAlpha(0f);
            target.getView().animate().alpha(1f).setDuration(220).start();
        }
    }

    private void updateTabs(int index) {
        for (int i = 0; i < tabs.length; i++) {
            boolean active = i == index;
            int color = Ui.color(this, active ? R.color.primary_dark : R.color.ink_faint);
            icons[i].setColorFilter(color);
            labels[i].setTextColor(color);
            icons[i].setImageResource(iconRes[i]);
            labels[i].setTypeface(null, active ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            if (active) {
                final ImageView icon = icons[i];
                icon.setScaleX(1f);
                icon.setScaleY(1f);
                icon.animate().scaleX(1.12f).scaleY(1.12f).setDuration(120)
                        .withEndAction(() -> icon.animate().scaleX(1f).scaleY(1f)
                                .setDuration(120).start())
                        .start();
            }
        }
    }

    /** 打开竖向播放流，可选定位到指定视频。 */
    public void openFeed(int loadType, String classifyId, String title, int startVideoId) {
        if (feedOpen) return;
        feedOpen = true;
        FeedFragment feed = FeedFragment.newInstance(loadType, classifyId, title, startVideoId);
        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction()
                .setCustomAnimations(R.anim.slide_up_fade, 0, 0, R.anim.slide_down_fade)
                .add(R.id.container, feed, "feed");
        Fragment currentTab = selected >= 0 ? fragments[selected] : null;
        if (currentTab != null && currentTab.isAdded()) transaction.hide(currentTab);
        transaction.commitAllowingStateLoss();
        bottomBar.setVisibility(View.GONE);
        applySystemBar(true);
    }

    /** 从播放流返回，恢复底部导航。 */
    public void closeFeed() {
        if (!feedOpen) return;
        feedOpen = false;
        Fragment feed = getSupportFragmentManager().findFragmentByTag("feed");
        if (feed != null) {
            FragmentTransaction transaction = getSupportFragmentManager().beginTransaction()
                    .setCustomAnimations(0, R.anim.slide_down_fade)
                    .remove(feed);
            Fragment currentTab = selected >= 0 ? fragments[selected] : null;
            if (currentTab != null && currentTab.isAdded()) transaction.show(currentTab);
            transaction.commitAllowingStateLoss();
        }
        bottomBar.setVisibility(View.VISIBLE);
        applySystemBar(false);
    }

    private void applySystemBar(boolean dark) {
        Window window = getWindow();
        int barColor = dark ? 0xFF05070A : Ui.color(this, R.color.bg);
        int navColor = dark ? 0xFF05070A : Ui.color(this, R.color.surface);
        window.setStatusBarColor(barColor);
        window.setNavigationBarColor(navColor);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (dark) {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        } else {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        decor.setSystemUiVisibility(flags);
    }

    @Override
    public void onBackPressed() {
        if (feedOpen) {
            closeFeed();
            return;
        }
        super.onBackPressed();
    }
}
