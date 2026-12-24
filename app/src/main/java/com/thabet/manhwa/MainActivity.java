package com.thabet.manhwa;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import android.text.*;
import android.view.WindowManager;
import android.widget.*;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;

public class MainActivity extends Activity {
    static final String API = "http://127.0.0.1:8089";
    EditText url;
    TextView status;
    LinearLayout pages;
    Button go;
    Process server;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        Button pick = new Button(this);
        pick.setText("اختر ملف الموديل (مرة وحدة)");
        pick.setOnClickListener(v -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1));
        url = new EditText(this);
        url.setHint("رابط الفصل");
        url.setSingleLine();
        go = new Button(this);
        go.setText("ترجمة");
        go.setOnClickListener(v -> start());
        status = new TextView(this);
        pages = new LinearLayout(this);
        pages.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(pages);
        root.addView(pick);
        root.addView(url);
        root.addView(go);
        root.addView(status);
        root.addView(scroll);
        setContentView(root);
    }

    void say(String s) { runOnUiThread(() -> status.setText(s)); }

    File model() { return new File(getFilesDir(), "model.gguf"); }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null) return;
        go.setEnabled(false);
        say("جاري نسخ الموديل...");
        new Thread(() -> {
            File tmp = new File(getFilesDir(), "model.tmp");
            try (InputStream in = getContentResolver().openInputStream(data.getData());
                 OutputStream out = new FileOutputStream(tmp)) {
                copy(in, out);
                if (!tmp.renameTo(model())) throw new IOException("rename");
                say("الموديل جاهز");
            } catch (Exception e) { say("خطأ: " + e); }
            runOnUiThread(() -> go.setEnabled(true));
        }).start();
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    static byte[] get(String link, String referer) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(link).openConnection();
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Chrome/130 Mobile");
        c.setRequestProperty("Referer", referer);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out);
            return out.toByteArray();
        }
    }

    void startServer() throws Exception {
        if (server != null && server.isAlive()) return;
        say("جاري تشغيل الموديل...");
        File log = new File(getFilesDir(), "server.log");
        server = new ProcessBuilder(
                getApplicationInfo().nativeLibraryDir + "/libllama-server.so",
                "-m", model().getPath(), "--jinja", "-c", "1024", "-np", "1",
                "-t", "4", "--host", "127.0.0.1", "--port", "8089")
                .redirectErrorStream(true).redirectOutput(log).start();
        for (int i = 0; i < 120 && server.isAlive(); i++) {
            try { get(API + "/health", API); return; }
            catch (IOException e) { Thread.sleep(1000); }
        }
        String text = new String(java.nio.file.Files.readAllBytes(log.toPath()));
        throw new IOException("الموديل ما اشتغل:\n"
                + text.substring(Math.max(0, text.length() - 700)));
    }

    String translate(String english) throws Exception {
        JSONObject msg = new JSONObject().put("role", "user").put("content",
                "Translate the following segment into Arabic, without additional explanation.\n\n" + english);
        JSONObject body = new JSONObject().put("messages", new JSONArray().put(msg))
                .put("temperature", 0.2).put("max_tokens", 200);
        HttpURLConnection c = (HttpURLConnection) new URL(API + "/v1/chat/completions").openConnection();
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = c.getOutputStream()) { out.write(body.toString().getBytes("UTF-8")); }
        ByteArrayOutputStream res = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) { copy(in, res); }
        return new JSONObject(res.toString("UTF-8")).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content").trim();
    }

    List<String> findImages(String page) throws Exception {
        String html = new String(get(page, page), "UTF-8");
        LinkedHashSet<String> links = new LinkedHashSet<>();
        Matcher tag = Pattern.compile("<img[^>]+>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (tag.find()) {
            for (String attr : new String[]{"data-src", "data-lazy-src", "src"}) {
                Matcher m = Pattern.compile("\\s" + attr + "\\s*=\\s*[\"']\\s*([^\"']+?)\\s*[\"']")
                        .matcher(tag.group());
                if (m.find() && !m.group(1).startsWith("data:")) {
                    links.add(new URL(new URL(page), m.group(1).replace("&amp;", "&")).toString());
                    break;
                }
            }
        }
        return new ArrayList<>(links);
    }

    void start() {
        if (!model().exists()) { say("اختر ملف الموديل أول"); return; }
        String link = url.getText().toString().trim();
        pages.removeAllViews();
        go.setEnabled(false);
        new Thread(() -> {
            try {
                startServer();
                say("جاري سحب الصور...");
                List<String> images = findImages(link);
                TextRecognizer ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                int shown = 0;
                for (int i = 0; i < images.size(); i++) {
                    say("صورة " + (i + 1) + " من " + images.size());
                    try { shown += page(get(images.get(i), link), ocr); }
                    catch (IOException e) { /* skip a broken image */ }
                }
                say(shown > 0 ? "خلصت" : "ما لقيت صور فصل في الرابط");
            } catch (Throwable e) { say("خطأ: " + e.getMessage()); }
            runOnUiThread(() -> go.setEnabled(true));
        }).start();
    }

    // long strips are cut into slices so the text stays readable for OCR
    int page(byte[] data, TextRecognizer ocr) throws Exception {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, size);
        if (size.outWidth < 300 || size.outHeight < 200) return 0;
        BitmapRegionDecoder dec = BitmapRegionDecoder.newInstance(data, 0, data.length, false);
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inMutable = true;
        opt.inPreferredConfig = Bitmap.Config.RGB_565;
        for (int y = 0; y < size.outHeight; y += 1600) {
            Bitmap bmp = dec.decodeRegion(
                    new Rect(0, y, size.outWidth, Math.min(y + 1600, size.outHeight)), opt);
            Text found = Tasks.await(ocr.process(InputImage.fromBitmap(bmp, 0)));
            Canvas canvas = new Canvas(bmp);
            for (Text.TextBlock block : found.getTextBlocks()) {
                Rect box = block.getBoundingBox();
                String en = block.getText().replace('\n', ' ');
                if (box == null || !en.matches(".*[A-Za-z]{2,}.*")) continue;
                draw(canvas, box, translate(en));
            }
            runOnUiThread(() -> {
                ImageView v = new ImageView(this);
                v.setAdjustViewBounds(true);
                v.setImageBitmap(bmp);
                pages.addView(v, new LinearLayout.LayoutParams(-1, -2));
            });
        }
        return 1;
    }

    void draw(Canvas canvas, Rect box, String arabic) {
        box.inset(-6, -6);
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        canvas.drawRect(box, white);
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        StaticLayout layout;
        float textSize = 40;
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
    protected void onDestroy() {
        if (server != null) server.destroy();
        super.onDestroy();
    }
}
