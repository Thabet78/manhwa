package com.thabet.manhwa;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import android.text.*;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.*;
import android.webkit.CookieManager;
import android.widget.*;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.concurrent.CompletableFuture;

public class MainActivity extends Activity {
    static final String API = "http://127.0.0.1:8089";
    EditText url;
    TextView status;
    WebView web;
    Button go;
    Process server;
    volatile boolean running;
    int counter;
    String agent, pageUrl;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        url = new EditText(this);
        url.setHint("رابط الفصل");
        url.setSingleLine();
        LinearLayout bar = new LinearLayout(this);
        Button open = button(bar, "فتح");
        go = button(bar, "ترجمة");
        Button pick = button(bar, "الموديل");
        status = new TextView(this);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView v, String u, Bitmap icon) {
                running = false;
                url.setText(u);
            }
        });
        agent = web.getSettings().getUserAgentString();
        open.setOnClickListener(v -> {
            String u = url.getText().toString().trim();
            web.loadUrl(u.startsWith("http") ? u : "https://" + u);
        });
        go.setOnClickListener(v -> {
            if (running) { running = false; say("جاري الإيقاف..."); }
            else start();
        });
        pick.setOnClickListener(v -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1));
        root.addView(url);
        root.addView(bar);
        root.addView(status);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    Button button(LinearLayout bar, String text) {
        Button x = new Button(this);
        x.setText(text);
        bar.addView(x, new LinearLayout.LayoutParams(0, -2, 1));
        return x;
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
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

    static void skip(ByteBuffer b, long n) { b.position((int) (b.position() + n)); }

    static void skipValue(ByteBuffer b, int type) {
        if (type == 8) skip(b, b.getLong());
        else if (type == 9) {
            int inner = b.getInt();
            for (long n = b.getLong(); n > 0; n--) skipValue(b, inner);
        } else skip(b, type >= 10 ? 8 : type >= 4 && type <= 6 ? 4
                : type == 2 || type == 3 ? 2 : 1);
    }

    // old model files store the STQ1_0 type as 42, the library expects 43
    static void fixModel(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
            ByteBuffer b = f.getChannel().map(FileChannel.MapMode.READ_WRITE, 0,
                    Math.min(f.length(), 64 << 20)).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt() != 0x46554747) throw new IOException("الملف مو GGUF");
            b.getInt();
            long tensors = b.getLong(), keys = b.getLong();
            for (long i = 0; i < keys; i++) {
                skip(b, b.getLong());
                skipValue(b, b.getInt());
            }
            for (long i = 0; i < tensors; i++) {
                skip(b, b.getLong());
                skip(b, 8L * b.getInt());
                if (b.getInt(b.position()) == 42) b.putInt(b.position(), 43);
                skip(b, 12);
            }
        }
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    byte[] get(String link) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(link).openConnection();
        c.setRequestProperty("User-Agent", agent);
        c.setRequestProperty("Referer", pageUrl);
        String cookie = CookieManager.getInstance().getCookie(link);
        if (cookie != null) c.setRequestProperty("Cookie", cookie);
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
        fixModel(model());
        File log = new File(getFilesDir(), "server.log");
        server = new ProcessBuilder(
                getApplicationInfo().nativeLibraryDir + "/libllama-server.so",
                "-m", model().getPath(), "--jinja", "-c", "1024", "-np", "1",
                "-t", "4", "--host", "127.0.0.1", "--port", "8089")
                .redirectErrorStream(true).redirectOutput(log).start();
        String last = "";
        for (int i = 0; i < 300 && server.isAlive(); i++) {
            try { get(API + "/health"); return; }
            catch (IOException e) { last = e.toString(); Thread.sleep(1000); }
        }
        String why = server.isAlive() ? "طول بالتحميل"
                : "طفى، رمز الخروج " + server.exitValue();
        String text = new String(java.nio.file.Files.readAllBytes(log.toPath()));
        throw new IOException("الموديل ما اشتغل (" + why + ")\n" + last + "\n"
                + text.substring(Math.max(0, text.length() - 300)));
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

    String js(String code) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        runOnUiThread(() -> web.evaluateJavascript(code, result::complete));
        return result.get();
    }

    void start() {
        if (!model().exists()) { say("اختر ملف الموديل أول"); return; }
        pageUrl = web.getUrl();
        if (pageUrl == null) { say("افتح صفحة الفصل أول"); return; }
        running = true;
        go.setText("إيقاف");
        new Thread(() -> {
            try {
                startServer();
                TextRecognizer ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                int done = 0;
                while (running) {
                    int id = ++counter;
                    // next untranslated image, starting from where the reader is
                    Object next = new JSONTokener(js("(function(){for(const m of document.images){"
                            + "if(m.dataset.tr)continue;"
                            + "const u=(m.dataset.src||m.dataset.lazySrc||m.currentSrc||m.src||'').trim();"
                            + "if(!u||u.startsWith('data:')||m.offsetWidth<200"
                            + "||m.getBoundingClientRect().bottom<0)continue;"
                            + "m.dataset.tr=" + id + ";return new URL(u,location.href).href}"
                            + "return null})()")).nextValue();
                    if (!(next instanceof String)) break;
                    say("أترجم صورة " + (++done));
                    try { image(id, get((String) next), ocr); }
                    catch (IOException e) { say("تخطيت صورة: " + e.getMessage()); }
                }
                say(done > 0 ? "خلصت" : "ما لقيت صور في الصفحة");
            } catch (Throwable e) { say("خطأ: " + e.getMessage()); }
            running = false;
            runOnUiThread(() -> go.setText("ترجمة"));
        }).start();
    }

    void image(int id, byte[] data, TextRecognizer ocr) throws Exception {
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inMutable = true;
        opt.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
        if (bmp == null || bmp.getWidth() < 300 || bmp.getHeight() < 200) return;
        Canvas canvas = new Canvas(bmp);
        for (int y = 0; y < bmp.getHeight() && running; y += 1600) {
            Bitmap slice = Bitmap.createBitmap(bmp, 0, y, bmp.getWidth(),
                    Math.min(1600, bmp.getHeight() - y));
            Text found = Tasks.await(ocr.process(InputImage.fromBitmap(slice, 0)));
            boolean changed = false;
            for (Text.TextBlock block : found.getTextBlocks()) {
                Rect box = block.getBoundingBox();
                String en = block.getText().replace('\n', ' ');
                if (!running || box == null || !en.matches(".*[A-Za-z]{2,}.*")) continue;
                box.offset(0, y);
                draw(canvas, box, translate(en));
                changed = true;
            }
            if (changed) show(id, bmp);
        }
    }

    void show(int id, Bitmap bmp) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
        String pic = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        js("(function(){const m=document.querySelector('img[data-tr=\"" + id + "\"]');if(!m)return;"
                + "const d='data:image/jpeg;base64," + pic + "';"
                + "if(m.parentElement.tagName=='PICTURE')"
                + "m.parentElement.querySelectorAll('source').forEach(s=>s.remove());"
                + "m.removeAttribute('srcset');m.dataset.src=d;m.dataset.lazySrc=d;m.src=d})()");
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
        running = false;
        if (server != null) server.destroy();
        super.onDestroy();
    }
}
