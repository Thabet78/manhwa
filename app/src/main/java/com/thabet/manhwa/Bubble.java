package com.thabet.manhwa;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognizer;
import java.util.*;

public class Bubble extends MainActivity {
    View panel;
    TextView dot;
    float startX, startY, dx, dy;
    boolean dragged;
    int font, cover, imageWidth;
    final Map<String, String> memory = new HashMap<>();

    static class Speech {
        Rect box;
        List<Text.Line> lines = new ArrayList<>();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences saved = getPreferences(MODE_PRIVATE);
        font = saved.getInt("font", 35);
        cover = saved.getInt("cover", 12);
        Button style = button((LinearLayout) go.getParent(), "الخط");
        style.setOnClickListener(v -> settings());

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

    void settings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 30, 40, 0);
        SeekBar a = slider(box, "حجم الخط", 70, font);
        SeekBar c = slider(box, "حجم التغطية البيضاء", 50, cover);
        new AlertDialog.Builder(this).setTitle("شكل الترجمة").setView(box)
                .setPositiveButton("حفظ", (d, w) -> {
                    font = Math.max(15, a.getProgress());
                    cover = c.getProgress();
                    getPreferences(MODE_PRIVATE).edit()
                            .putInt("font", font).putInt("cover", cover).apply();
                    say("انحفظ. اضغط فتح ثم ترجمة لإعادة الرسم");
                }).show();
    }

    SeekBar slider(LinearLayout box, String name, int max, int value) {
        TextView label = new TextView(this);
        label.setText(name);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(value);
        box.addView(label);
        box.addView(bar);
        return bar;
    }

    // two boxes belong to one speech bubble when they are about a line apart
    static boolean near(Rect a, Rect b, int h) {
        Rect wide = new Rect(a);
        wide.inset(-h, -h * 3 / 4);
        return Rect.intersects(wide, b);
    }

    static void add(Speech s, Text.Line line) {
        Rect r = line.getBoundingBox();
        int at = s.lines.size();
        while (at > 0) {
            Rect p = s.lines.get(at - 1).getBoundingBox();
            if (Math.abs(p.centerY() - r.centerY()) < r.height() / 2 && p.left > r.left) at--;
            else break;
        }
        s.lines.add(at, line);
    }

    @Override
    void image(int id, byte[] data, TextRecognizer ocr) throws Exception {
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inMutable = true;
        opt.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
        if (bmp == null || bmp.getWidth() < 300 || bmp.getHeight() < 200) return;
        imageWidth = bmp.getWidth();
        Canvas canvas = new Canvas(bmp);
        for (int y = 0; y < bmp.getHeight() && running; y += 1600) {
            Bitmap slice = Bitmap.createBitmap(bmp, 0, y, bmp.getWidth(),
                    Math.min(1600, bmp.getHeight() - y));
            Text found = Tasks.await(ocr.process(InputImage.fromBitmap(slice, 0)));
            List<Text.Line> lines = new ArrayList<>();
            for (Text.TextBlock block : found.getTextBlocks())
                for (Text.Line line : block.getLines())
                    if (line.getBoundingBox() != null) lines.add(line);
            lines.sort((p, q) -> p.getBoundingBox().top - q.getBoundingBox().top);

            List<Speech> speeches = new ArrayList<>();
            for (Text.Line line : lines) {
                Rect r = line.getBoundingBox();
                Speech home = null;
                for (Speech s : speeches)
                    if (near(s.box, r, r.height())) { home = s; break; }
                if (home == null) {
                    home = new Speech();
                    home.box = new Rect(r);
                    speeches.add(home);
                } else home.box.union(r);
                add(home, line);
            }

            boolean changed = false;
            for (Speech s : speeches) {
                StringBuilder en = new StringBuilder();
                for (Text.Line line : s.lines) en.append(line.getText()).append(' ');
                String text = en.toString().trim();
                if (!running || !text.matches(".*[A-Za-z]{2,}.*")) continue;
                String arabic = memory.get(text);
                if (arabic == null) {
                    arabic = translate(text);
                    memory.put(text, arabic);
                }
                s.box.offset(0, y);
                draw(canvas, s.box, arabic);
                changed = true;
            }
            if (changed) show(id, bmp);
        }
    }

    @Override
    void draw(Canvas canvas, Rect box, String arabic) {
        int pad = cover * imageWidth / 800;
        box.inset(-pad, -pad);
        Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        white.setColor(Color.WHITE);
        float round = Math.min(box.width(), box.height()) / 4f;
        canvas.drawRoundRect(new RectF(box), round, round, white);
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        float textSize = font * imageWidth / 1000f;
        StaticLayout layout;
        do {
            paint.setTextSize(textSize);
            layout = StaticLayout.Builder
                    .obtain(arabic, 0, arabic.length(), paint, Math.max(box.width(), 40))
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setTextDirection(TextDirectionHeuristics.RTL).build();
            textSize -= 2;
        } while (layout.getHeight() > box.height() && textSize >= 12);
        canvas.save();
        canvas.translate(box.left, box.top + (box.height() - layout.getHeight()) / 2f);
        layout.draw(canvas);
        canvas.restore();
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
