package com.thabet.manhwa;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public class Bubble extends MainActivity {
    View panel;
    TextView dot;
    float startX, startY, dx, dy;
    boolean dragged;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = (LinearLayout) status.getParent();
        root.removeView(web);
        ((ViewGroup) root.getParent()).removeView(root);
        root.setFitsSystemWindows(false);
        root.setBackgroundColor(0xEE222222);
        panel = root;

        int size = (int) (60 * getResources().getDisplayMetrics().density);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFF2196F3);
        dot = new TextView(this);
        dot.setText("ترجم");
        dot.setTextColor(Color.WHITE);
        dot.setGravity(Gravity.CENTER);
        dot.setBackground(circle);
        dot.setElevation(20);

        FrameLayout screen = new FrameLayout(this);
        screen.setFitsSystemWindows(true);
        screen.addView(web, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(panel, new FrameLayout.LayoutParams(-1, -2));
        screen.addView(dot, new FrameLayout.LayoutParams(size, size,
                Gravity.BOTTOM | Gravity.RIGHT));
        setContentView(screen);

        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        dot.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                startX = e.getRawX();
                startY = e.getRawY();
                dx = v.getX() - startX;
                dy = v.getY() - startY;
                dragged = false;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                if (Math.hypot(e.getRawX() - startX, e.getRawY() - startY) > slop)
                    dragged = true;
                if (dragged) {
                    v.setX(Math.max(0, Math.min(e.getRawX() + dx, screen.getWidth() - size)));
                    v.setY(Math.max(0, Math.min(e.getRawY() + dy, screen.getHeight() - size)));
                }
            } else if (e.getAction() == MotionEvent.ACTION_UP && !dragged) {
                panel.setVisibility(panel.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
            }
            return true;
        });
    }

    @Override
    void say(String s) {
        super.say(s);
        runOnUiThread(() -> {
            if (s.startsWith("أترجم صورة ")) {
                dot.setText(s.substring(11));
                if (s.endsWith(" 1")) panel.setVisibility(View.GONE);
            } else if (s.startsWith("خلصت")) {
                dot.setText("✓");
                panel.setVisibility(View.GONE);
            } else if (s.startsWith("خطأ")) {
                panel.setVisibility(View.VISIBLE);
            }
        });
    }
}
