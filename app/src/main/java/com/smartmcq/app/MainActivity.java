package com.smartmcq.app;

import android.app.*;
import android.os.*;
import android.content.*;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.google.android.gms.tasks.Tasks;

import org.json.*;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {

    LinearLayout screen;
    SharedPreferences prefs;

    ArrayList<JSONObject> bank = new ArrayList<>();
    ArrayList<JSONObject> session = new ArrayList<>();
    ArrayList<JSONObject> pending = new ArrayList<>();

    ArrayList<String> issues = new ArrayList<>();

    ExecutorService worker =
            Executors.newSingleThreadExecutor();

    TextRecognizer recognizer;

    int index = 0;
    int duplicates = 0;
    int extracted = 0;
    int conflicts = 0;
    int pages = 0;
    int files = 0;

    int BLUE = Color.parseColor("#2563EB");
    int GREEN = Color.parseColor("#15803D");
    int RED = Color.parseColor("#DC2626");

    int BG, TEXT, CARD;

    boolean importing = false;
    boolean onHome = true;

    static final Pattern QUESTION =
        Pattern.compile(
            "(?im)^\\s*(?:Q(?:uestion)?\\s*)?" +
            "\\d{1,5}\\s*[.):\\-]\\s+"
        );

    static final Pattern OPTION =
        Pattern.compile(
            "(?im)^\\s*\\(?([A-D])\\s*[.)\\]:-]\\s*"
        );

    static final Pattern ANSWER =
        Pattern.compile(
            "(?im)^\\s*(?:correct\\s*answer|answer|ans)" +
            "\\s*[:.\\-]?\\s*\\(?([A-D])\\)?\\b"
        );

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        PDFBoxResourceLoader.init(getApplicationContext());

        recognizer = TextRecognition.getClient(
            TextRecognizerOptions.DEFAULT_OPTIONS
        );

        prefs = getSharedPreferences(
            "smart_mcq", MODE_PRIVATE
        );

        boolean dark =
            (getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;

        BG = Color.parseColor(
            dark ? "#0F172A" : "#F1F5F9"
        );

        TEXT = Color.parseColor(
            dark ? "#F8FAFC" : "#172554"
        );

        CARD = Color.parseColor(
            dark ? "#1E293B" : "#FFFFFF"
        );

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);

        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(18), dp(28), dp(18), dp(30));

        scroll.addView(screen);
        setContentView(scroll);

        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(
                insets.getSystemWindowInsetLeft(),
                insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom()
            );
            return insets;
        });

        load();
        home();
    }

    int dp(int value) {
        return Math.round(
            value * getResources()
                .getDisplayMetrics().density
        );
    }

    GradientDrawable background(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(15));
        return d;
    }

    void clear() {
        screen.removeAllViews();
        onHome = false;

        ((ScrollView) screen.getParent())
            .scrollTo(0, 0);
    }

    TextView text(String value, int size) {
        TextView t = new TextView(this);

        t.setText(value);
        t.setTextColor(TEXT);
        t.setTextSize(size);
        t.setPadding(
            dp(8), dp(10), dp(8), dp(10)
        );

        screen.addView(t);
        return t;
    }

    void title(String value) {
        TextView t = text(value, 27);
        t.setTypeface(Typeface.DEFAULT_BOLD);
    }

    void card(String value) {
        TextView t = text(value, 17);
        t.setBackground(background(CARD));
        t.setPadding(
            dp(18), dp(18), dp(18), dp(18)
        );
    }

    Button button(String label, Runnable action) {
        return button(label, BLUE, action);
    }

    Button button(
        String label, int color, Runnable action
    ) {
        Button b = new Button(this);

        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackground(background(color));
        b.setMinHeight(dp(56));

        LinearLayout.LayoutParams p =
            new LinearLayout.LayoutParams(
                -1, -2
            );

        p.setMargins(0, dp(7), 0, dp(7));

        screen.addView(b, p);

        b.setOnClickListener(v -> action.run());

        return b;
    }

    void toast(String value) {
        Toast.makeText(
            this, value, Toast.LENGTH_LONG
        ).show();
    }

    void home() {
        clear();
        onHome = true;

        title("Smart MCQ");
        text("Prepare. Practice. Succeed.", 16);

        int attempted = prefs.getInt("attempted", 0);
        int correct = prefs.getInt("correct", 0);

        int accuracy = attempted == 0
            ? 0 : correct * 100 / attempted;

        card(
            "YOUR PROGRESS\n\n" +
            "Questions:  " + bank.size() +
            "\nAttempted:  " + attempted +
            "\nAccuracy:  " + accuracy + "%"
        );

        button("Import PDF Files", this::pickPDF);
        button("Question Bank", this::showBank);
        button("Practice MCQs", () -> start(0));
        button("Bookmarked Questions", () -> start(1));
        button("Revise Wrong Answers", () -> start(2));
        button("Needs Verification", this::review);
        button("Import Report", this::report);
        button("Performance Statistics", this::stats);

        text(
            "Offline mode • Local storage • Version 1.0",
            13
        );
    }

    void pickPDF() {
        if (importing) {
            toast("Import already running.");
            return;
        }

        Intent i = new Intent(
            Intent.ACTION_OPEN_DOCUMENT
        );

        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/pdf");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);

        startActivityForResult(i, 101);
    }

    @Override
    protected void onActivityResult(
        int request, int result, Intent data
    ) {
        super.onActivityResult(request, result, data);

        if (request != 101 ||
            result != RESULT_OK ||
            data == null) return;

        ArrayList<Uri> uris = new ArrayList<>();

        if (data.getClipData() != null) {
            ClipData clip = data.getClipData();

            for (int i = 0; i < clip.getItemCount(); i++) {
                uris.add(
                    clip.getItemAt(i).getUri()
                );
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }

        if (!uris.isEmpty()) importPDFs(uris);
    }

    String filename(Uri uri) {
        try (Cursor c = getContentResolver().query(
            uri, null, null, null, null
        )) {
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(
                    OpenableColumns.DISPLAY_NAME
                );

                if (n >= 0) return c.getString(n);
            }
        } catch (Exception ignored) {}

        return "Imported PDF";
    }

    void importPDFs(ArrayList<Uri> uris) {
        importing = true;

        pending.clear();
        issues.clear();

        duplicates = 0;
        extracted = 0;
        conflicts = 0;
        pages = 0;
        files = uris.size();

        clear();

        title("Analysing PDFs");

        TextView status = text(
            "Preparing offline extraction...", 17
        );

        ProgressBar progress = new ProgressBar(this);
        screen.addView(progress);

        worker.execute(() -> {

            for (Uri uri : uris) {
                String name = filename(uri);

                try (
                    InputStream input =
                        getContentResolver()
                            .openInputStream(uri);

                    PDDocument doc =
                        PDDocument.load(input)
                ) {
                    PDFTextStripper stripper =
                        new PDFTextStripper();

                    stripper.setSortByPosition(true);

                    for (
                        int page = 1;
                        page <= doc.getNumberOfPages();
                        page++
                    ) {
                        pages++;

                        final int p = page;

                        runOnUiThread(() ->
                            status.setText(
                                name + "\nPage " + p
                            )
                        );

                        try {
                            stripper.setStartPage(page);
                            stripper.setEndPage(page);

                            String raw =
                                stripper.getText(doc);

                            if (raw.trim().length() < 30) {
                                raw = ocr(uri, page - 1);
                            }

                            parse(
                                raw,
                                name + ", page " + page
                            );

                        } catch (Exception e) {
                            issues.add(
                                name + ", page " + page +
                                ": extraction failed"
                            );
                        }
                    }

                } catch (Exception e) {
                    issues.add(
                        name +
                        ": could not open PDF"
                    );
                }
            }

            runOnUiThread(() -> {
                for (JSONObject q : pending) {
                    addUnique(q);
                }

                save();
                saveReport();

                importing = false;

                report();
            });
        });
    }

    String ocr(Uri uri, int pageIndex)
        throws Exception {

        try (
            ParcelFileDescriptor fd =
                getContentResolver()
                    .openFileDescriptor(uri, "r");

            PdfRenderer renderer =
                new PdfRenderer(fd);

            PdfRenderer.Page page =
                renderer.openPage(pageIndex)
        ) {
            float scale = Math.min(
                2.5f,
                2200f / Math.max(
                    page.getWidth(),
                    page.getHeight()
                )
            );

            int w = Math.max(
                1, (int)(page.getWidth() * scale)
            );

            int h = Math.max(
                1, (int)(page.getHeight() * scale)
            );

            Bitmap image = Bitmap.createBitmap(
                w, h, Bitmap.Config.ARGB_8888
            );

            image.eraseColor(Color.WHITE);

            try {
                page.render(
                    image, null, null,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                );

                InputImage input =
                    InputImage.fromBitmap(image, 0);

                return Tasks.await(
                    recognizer.process(input)
                ).getText();

            } finally {
                image.recycle();
            }
        }
    }

    void parse(String raw, String source) {
        Matcher qm = QUESTION.matcher(raw);

        ArrayList<Integer> starts =
            new ArrayList<>();

        while (qm.find()) {
            starts.add(qm.start());
        }

        if (starts.isEmpty()) {
            issues.add(
                source +
                ": no numbered questions detected; " +
                "manual review needed"
            );
            return;
        }

        for (int i = 0; i < starts.size(); i++) {
            int end = i + 1 < starts.size()
                ? starts.get(i + 1)
                : raw.length();

            String block = raw.substring(
                starts.get(i), end
            ).trim();

            try {
                JSONObject q = parseQuestion(
                    block, source
                );

                if (q != null) {
                    pending.add(q);
                    extracted++;
                } else {
                    issues.add(
                        source +
                        ": incomplete or unclear MCQ\n" +
                        block
                    );
                }

            } catch (Exception e) {
                issues.add(
                    source +
                    ": parsing failed\n" + block
                );
            }
        }
    }

    JSONObject parseQuestion(
        String block, String source
    ) throws Exception {

        Matcher am = ANSWER.matcher(block);

        String answer = "";

        if (am.find()) {
            answer = am.group(1)
                .toUpperCase(Locale.ROOT);

            block = block.substring(
                0, am.start()
            ).trim();
        }

        Matcher om = OPTION.matcher(block);

        int[] positions = new int[4];
        int[] ends = new int[4];

        int count = 0;

        while (om.find()) {
            if (count >= 4) return null;

            char letter = Character.toUpperCase(
                om.group(1).charAt(0)
            );

            if (letter != 'A' + count) {
                return null;
            }

            positions[count] = om.start();
            ends[count] = om.end();

            count++;
        }

        if (count != 4) return null;

        String question =
            QUESTION.matcher(
                block.substring(
                    0, positions[0]
                ).trim()
            ).replaceFirst("").trim();

        if (question.isEmpty()) return null;

        JSONArray options = new JSONArray();

        for (int i = 0; i < 4; i++) {
            int end = i == 3
                ? block.length()
                : positions[i + 1];

            String option = block.substring(
                ends[i], end
            ).trim();

            if (option.isEmpty()) return null;

            options.put(option);
        }

        JSONObject q = new JSONObject();

        q.put("question", question);
        q.put("options", options);
        q.put("answer", answer);
        q.put("source", source);
        q.put("bookmark", false);
        q.put("wrong", false);
        q.put("conflict", false);

        return q;
    }

    String normal(String s) {
        return s.toLowerCase(Locale.ROOT)
            .replaceAll("\\s+", " ")
            .trim();
    }

    String signature(JSONObject q) {
        JSONArray options = q.optJSONArray("options");

        ArrayList<String> list = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            list.add(normal(options.optString(i)));
        }

        Collections.sort(list);

        return normal(q.optString("question"))
            + "|" + new JSONArray(list).toString();
    }

    String answerText(JSONObject q) {
        String answer = q.optString("answer");

        if (!answer.matches("[A-D]")) return "";

        return normal(
            q.optJSONArray("options").optString(
                answer.charAt(0) - 'A'
            )
        );
    }

    void addUnique(JSONObject q) {
        String key = signature(q);

        for (JSONObject old : bank) {
            if (!signature(old).equals(key)) {
                continue;
            }

            duplicates++;

            String a = answerText(old);
            String b = answerText(q);

            issues.add(
                "Duplicate excluded:\n" +
                q.optString("source") +
                "\nRetained: " +
                old.optString("source") +
                "\n" + q.optString("question")
            );

            try {
                if (!a.isEmpty() &&
                    !b.isEmpty() &&
                    !a.equals(b)) {

                    old.put("conflict", true);
                    conflicts++;

                    issues.add(
                        "Conflicting answers:\n" +
                        old.optString("source") +
                        ": " + a + "\n" +
                        q.optString("source") +
                        ": " + b
                    );
                }

                if (a.isEmpty() && !b.isEmpty()) {
                    JSONArray options =
                        old.optJSONArray("options");

                    for (int i = 0; i < 4; i++) {
                        if (normal(options.optString(i))
                            .equals(b)) {

                            old.put(
                                "answer",
                                String.valueOf(
                                    (char)('A' + i)
                                )
                            );

                            break;
                        }
                    }
                }

            } catch (JSONException ignored) {}

            return;
        }

        bank.add(q);
    }

    void save() {
        prefs.edit().putString(
            "bank",
            new JSONArray(bank).toString()
        ).apply();
    }

    void load() {
        try {
            JSONArray data = new JSONArray(
                prefs.getString("bank", "[]")
            );

            for (int i = 0; i < data.length(); i++) {
                bank.add(data.getJSONObject(i));
            }

            JSONArray log = new JSONArray(
                prefs.getString("issues", "[]")
            );

            for (int i = 0; i < log.length(); i++) {
                issues.add(log.getString(i));
            }

        } catch (Exception e) {
            toast("Stored data needs verification.");
        }
    }

    void saveReport() {
        prefs.edit()
            .putInt("files", files)
            .putInt("pages", pages)
            .putInt("extracted", extracted)
            .putInt("duplicates", duplicates)
            .putInt("conflicts", conflicts)
            .putString(
                "issues",
                new JSONArray(issues).toString()
            )
            .apply();
    }

    void report() {
        clear();
        title("Import Report");

        int e = prefs.getInt("extracted", 0);
        int d = prefs.getInt("duplicates", 0);

        card(
            "LAST IMPORT\n\n" +
            "PDFs selected: " +
            prefs.getInt("files", 0) +
            "\nPages processed: " +
            prefs.getInt("pages", 0) +
            "\nMCQs extracted: " + e +
            "\nDuplicates excluded: " + d +
            "\nNew questions: " + (e - d) +
            "\nAnswer conflicts: " +
            prefs.getInt("conflicts", 0) +
            "\nTotal question bank: " + bank.size()
        );

        text("Review log", 21);

        if (issues.isEmpty()) {
            text("No recorded issues.", 15);
        }

        for (String issue : issues) {
            card(issue);
        }

        button("Back to Home", this::home);
    }

    void showBank() {
        clear();
        title("Question Bank");

        EditText search = new EditText(this);
        search.setHint("Search questions");
        search.setHintTextColor(Color.GRAY);
        search.setTextColor(TEXT);

        screen.addView(search);

        button("Search", () ->
            listQuestions(
                search.getText().toString(), false
            )
        );

        button("Show All Questions", () ->
            listQuestions("", false)
        );

        button("Back to Home", this::home);
    }

    void listQuestions(String query, boolean review) {
        clear();

        title(review
            ? "Needs Verification"
            : "Question Bank"
        );

        int number = 0;

        for (JSONObject q : bank) {
            if (review && verified(q)) continue;

            if (!normal(q.optString("question"))
                .contains(normal(query))) continue;

            number++;

            StringBuilder value =
                new StringBuilder(
                    "Q" + number + ". " +
                    q.optString("question")
                );

            JSONArray opts = q.optJSONArray("options");

            for (int i = 0; i < 4; i++) {
                value.append("\n\n")
                    .append((char)('A' + i))
                    .append(") ")
                    .append(opts.optString(i));
            }

            value.append("\n\nAnswer: ");

            if (q.optBoolean("conflict")) {
                value.append(
                    "Conflicting answers — verify"
                );
            } else {
                String ans = q.optString("answer");

                value.append(ans.isEmpty()
                    ? "Answer not provided"
                    : ans
                );
            }

            value.append("\n\nSource: ")
                .append(q.optString("source"));

            card(value.toString());

            button(
                "Review / Set Answer",
                () -> editAnswer(q)
            );
        }

        if (number == 0) {
            text("No matching questions.", 17);
        }

        button("Back to Home", this::home);
    }

    boolean verified(JSONObject q) {
        return q.optString("answer")
            .matches("[A-D]") &&
            !q.optBoolean("conflict");
    }

    void review() {
        listQuestions("", true);
    }

    void editAnswer(JSONObject q) {
        new AlertDialog.Builder(this)
            .setTitle("Select verified answer")
            .setItems(
                new String[]{
                    "A", "B", "C", "D",
                    "Answer not provided"
                },
                (dialog, which) -> {
                    try {
                        q.put(
                            "answer",
                            which == 4
                                ? ""
                                : String.valueOf(
                                    (char)('A' + which)
                                )
                        );

                        q.put("conflict", false);

                        save();
                        toast("Question updated.");
                        review();

                    } catch (JSONException ignored) {}
                }
            )
            .setNegativeButton("Cancel", null)
            .show();
    }

    void start(int mode) {
        session.clear();

        for (JSONObject q : bank) {
            if (!verified(q)) continue;

            if (mode == 1 &&
                !q.optBoolean("bookmark")) {
                continue;
            }

            if (mode == 2 &&
                !q.optBoolean("wrong")) {
                continue;
            }

            session.add(q);
        }

        if (session.isEmpty()) {
            toast(
                "No eligible questions. Import PDFs " +
                "or review missing answers first."
            );
            return;
        }

        Collections.shuffle(session);

        index = 0;
        practice();
    }

    void practice() {
        clear();

        if (index >= session.size()) {
            title("Practice Complete");
            card(
                "You completed " +
                session.size() + " questions."
            );

            button("View Statistics", this::stats);
            button("Back to Home", this::home);
            return;
        }

        JSONObject q = session.get(index);

        title(
            "Question " + (index + 1) +
            " / " + session.size()
        );

        card(q.optString("question"));

        JSONArray options = q.optJSONArray("options");

        Button[] choices = new Button[4];

        for (int i = 0; i < 4; i++) {
            final int selected = i;

            String label =
                (char)('A' + i) + ") " +
                options.optString(i);

            choices[i] = button(
                label,
                () -> check(q, selected, choices)
            );
        }

        button(
            q.optBoolean("bookmark")
                ? "Remove Bookmark"
                : "Bookmark Question",
            () -> {
                try {
                    boolean saved =
                        !q.optBoolean("bookmark");

                    q.put("bookmark", saved);
                    save();

                    toast(saved
                        ? "Bookmark saved."
                        : "Bookmark removed."
                    );
                } catch (JSONException ignored) {}
            }
        );

        button("End Practice", this::home);
    }

    void check(
        JSONObject q,
        int selected,
        Button[] choices
    ) {
        int correct =
            q.optString("answer").charAt(0) - 'A';

        boolean success = selected == correct;

        for (Button b : choices) {
            b.setClickable(false);
        }

        choices[correct].setBackground(
            background(GREEN)
        );

        if (!success) {
            choices[selected].setBackground(
                background(RED)
            );
        }

        int attempts = prefs.getInt("attempted", 0);
        int right = prefs.getInt("correct", 0);

        prefs.edit()
            .putInt("attempted", attempts + 1)
            .putInt(
                "correct",
                right + (success ? 1 : 0)
            )
            .apply();

        try {
            q.put("wrong", !success);
            save();

        } catch (JSONException ignored) {}

        card(
            (success ? "Correct!" : "Incorrect") +
            "\nCorrect answer: " +
            q.optString("answer") +
            "\n\nSource: " +
            q.optString("source")
        );

        button("Next Question", () -> {
            index++;
            practice();
        });

        ((ScrollView) screen.getParent()).post(
            () -> ((ScrollView) screen.getParent())
                .fullScroll(View.FOCUS_DOWN)
        );
    }

    void stats() {
        clear();
        title("Performance");

        int attempted = prefs.getInt("attempted", 0);
        int correct = prefs.getInt("correct", 0);

        int saved = 0;
        int wrong = 0;
        int missing = 0;

        for (JSONObject q : bank) {
            if (q.optBoolean("bookmark")) saved++;
            if (q.optBoolean("wrong")) wrong++;
            if (!verified(q)) missing++;
        }

        card(
            "Total questions: " + bank.size() +
            "\n\nTotal attempts: " + attempted +
            "\nCorrect: " + correct +
            "\nIncorrect: " + (attempted - correct) +
            "\nAccuracy: " +
            (attempted == 0
                ? 0
                : correct * 100 / attempted) +
            "%\n\nBookmarked: " + saved +
            "\nQuestions to revise: " + wrong +
            "\nNeeds verification: " + missing
        );

        button("Back to Home", this::home);
    }

    @Override
    public void onBackPressed() {
        if (importing) {
            toast("Please wait for PDF analysis.");
            return;
        }

        if (onHome) {
            super.onBackPressed();
        } else {
            home();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        worker.shutdown();

        if (!importing) {
            recognizer.close();
        }
    }
}
