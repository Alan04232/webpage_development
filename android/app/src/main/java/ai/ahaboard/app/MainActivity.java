package ai.ahaboard.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Standalone native AhaBoard Android app:
 * - Whiteboard AI tutor (Topic / Exam Prep / Homework) with live SSE streaming & Demo Mode
 * - Direct OpenAI-compatible API connection & tutor customization
 * - Light / Dark / System theme support
 * - In-app Guide & FAQ
 */
public class MainActivity extends Activity {

    private static final int SCREEN_BOARD = 0;
    private static final int SCREEN_SETTINGS = 1;
    private static final int SCREEN_GUIDE = 2;
    private static final int REQ_PICK_FILE = 1001;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<TutorClient.ChatTurn> history = new ArrayList<>();
    private final Random random = new Random();

    private AppSettings settings;
    private ThemePalette palette;
    private FrameLayout root;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    private int currentScreen = SCREEN_BOARD;
    private String currentMode = TutorClient.MODE_TOPIC;
    private String currentPrompt = "";
    private String attachedLabel = "";
    private String attachedContent = "";
    private final StringBuilder boardText = new StringBuilder();
    private String boardMeta = "";
    private String boardError = "";
    private boolean isStreaming = false;
    private AtomicBoolean cancelFlag = new AtomicBoolean(false);

    // Board view references updated during streaming
    private TextView boardContentView;
    private TextView boardMetaView;
    private TextView boardErrorView;
    private View boardCardView;
    private Button startBtn;
    private ScrollView boardScrollView;
    private EditText promptInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new AppSettings(this);
        root = new FrameLayout(this);
        setContentView(root);
        tts = new TextToSpeech(this, status -> ttsReady = (status == TextToSpeech.SUCCESS));
        render();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            io.execute(() -> {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    if (is == null) return;
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null && sb.length() < 4000) {
                        sb.append(line).append("\n");
                    }
                    String name = queryDisplayName(uri);
                    runOnUiThread(() -> {
                        attachedLabel = name;
                        attachedContent = sb.toString().trim();
                        Toast.makeText(this, "Attached: " + name, Toast.LENGTH_SHORT).show();
                        render();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(
                            this, "Could not read file: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            });
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if ("system".equals(settings.getThemeMode())) {
            render();
        }
    }

    @Override
    public void onBackPressed() {
        if (currentScreen != SCREEN_BOARD) {
            currentScreen = SCREEN_BOARD;
            render();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        cancelFlag.set(true);
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        io.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ Render

    private void render() {
        palette = ThemePalette.resolve(this, settings.getThemeMode());
        palette.applyToWindow(this);
        root.setBackgroundColor(palette.bg);
        root.removeAllViews();

        if (currentScreen == SCREEN_SETTINGS) {
            root.addView(buildSettingsScreen());
        } else if (currentScreen == SCREEN_GUIDE) {
            root.addView(buildGuideScreen());
        } else {
            root.addView(buildBoardScreen());
        }
    }

    private LinearLayout buildTopBar(String subtitle, boolean showBack) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(palette.topBar);
        bar.setPadding(dp(16), dp(10), dp(12), dp(10));

        if (showBack) {
            TextView back = new TextView(this);
            back.setText("← Back");
            back.setTextSize(14);
            back.setTypeface(Typeface.DEFAULT_BOLD);
            back.setTextColor(palette.accent);
            back.setPadding(0, dp(4), dp(14), dp(4));
            back.setOnClickListener(v -> {
                currentScreen = SCREEN_BOARD;
                render();
            });
            bar.addView(back);
        }

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView brand = new TextView(this);
        brand.setText(subtitle == null ? "ahaboard." : subtitle);
        brand.setTextSize(19);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setTextColor(palette.topBarText);
        titleCol.addView(brand);
        bar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!showBack) {
            // Quick Dark/Light toggle
            TextView themeBtn = headerChip(palette.isDark ? "☀ Light" : "🌙 Dark");
            themeBtn.setOnClickListener(v -> {
                settings.setThemeMode(palette.isDark ? "light" : "dark");
                render();
            });
            bar.addView(themeBtn);

            TextView guideBtn = headerChip("Guide");
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gp.leftMargin = dp(6);
            guideBtn.setOnClickListener(v -> {
                currentScreen = SCREEN_GUIDE;
                render();
            });
            bar.addView(guideBtn, gp);

            TextView settingsBtn = headerChip("API & Settings");
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.leftMargin = dp(6);
            settingsBtn.setOnClickListener(v -> {
                currentScreen = SCREEN_SETTINGS;
                render();
            });
            bar.addView(settingsBtn, sp);
        }

        return bar;
    }

    private TextView headerChip(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(palette.topBarText);
        GradientDrawable bg = rounded(0x22FFFFFF, 8);
        tv.setBackground(bg);
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        return tv;
    }

    // ------------------------------------------------------------ Board Screen

    private View buildBoardScreen() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(buildTopBar(null, false), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boardScrollView = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(24));

        // Hero headline
        TextView headline = new TextView(this);
        headline.setText("Stuck? Watch it drawn out.");
        headline.setTextSize(22);
        headline.setTypeface(Typeface.DEFAULT_BOLD);
        headline.setTextColor(palette.text);
        body.addView(headline);

        // Status pill (Live API vs Demo Mode)
        TextView connStatus = new TextView(this);
        String statusText = settings.hasApiKey()
                ? "Connected: " + settings.getModel() + " · " + settings.getLanguage()
                : "Demo Mode · Tap 'API & Settings' to connect your AI key";
        connStatus.setText(statusText);
        connStatus.setTextSize(12.5f);
        connStatus.setTextColor(settings.hasApiKey() ? palette.success : palette.textMuted);
        connStatus.setPadding(0, dp(4), 0, dp(12));
        connStatus.setOnClickListener(v -> {
            currentScreen = SCREEN_SETTINGS;
            render();
        });
        body.addView(connStatus);

        // Mode tabs
        LinearLayout modesRow = new LinearLayout(this);
        modesRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] modeIds = {TutorClient.MODE_TOPIC, TutorClient.MODE_EXAM, TutorClient.MODE_HOMEWORK};
        for (int i = 0; i < modeIds.length; i++) {
            final String modeId = modeIds[i];
            boolean selected = modeId.equals(currentMode);
            TextView tab = new TextView(this);
            tab.setText(TutorClient.modeLabel(modeId));
            tab.setTextSize(13.5f);
            tab.setTypeface(Typeface.DEFAULT_BOLD);
            tab.setGravity(Gravity.CENTER);
            tab.setTextColor(selected ? palette.accentText : palette.text);
            GradientDrawable tabBg = rounded(selected ? palette.accent : palette.chipBg, 10);
            if (!selected) {
                tabBg.setStroke(dp(1), palette.border);
            }
            tab.setBackground(tabBg);
            tab.setPadding(dp(12), dp(9), dp(12), dp(9));
            tab.setOnClickListener(v -> {
                if (!isStreaming) {
                    currentMode = modeId;
                    render();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            modesRow.addView(tab, lp);
        }
        body.addView(modesRow);

        // Ask Card
        LinearLayout askCard = new LinearLayout(this);
        askCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable askBg = rounded(palette.surface, 14);
        askBg.setStroke(dp(1.5f), palette.border);
        askCard.setBackground(askBg);
        askCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        askLp.topMargin = dp(12);

        promptInput = new EditText(this);
        promptInput.setText(currentPrompt);
        promptInput.setHint(TutorClient.modePlaceholder(currentMode));
        promptInput.setHintTextColor(palette.textMuted);
        promptInput.setTextColor(palette.text);
        promptInput.setTextSize(15);
        promptInput.setMinLines(3);
        promptInput.setMaxLines(6);
        promptInput.setGravity(Gravity.TOP | Gravity.START);
        promptInput.setBackground(null);
        askCard.addView(promptInput);

        if (!attachedLabel.isEmpty()) {
            LinearLayout attachChip = new LinearLayout(this);
            attachChip.setOrientation(LinearLayout.HORIZONTAL);
            attachChip.setGravity(Gravity.CENTER_VERTICAL);
            attachChip.setBackground(rounded(palette.chipBg, 8));
            attachChip.setPadding(dp(10), dp(6), dp(10), dp(6));
            LinearLayout.LayoutParams aclp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            aclp.topMargin = dp(6);

            TextView attachText = new TextView(this);
            attachText.setText("Attached: " + attachedLabel + "  ✕");
            attachText.setTextSize(12);
            attachText.setTextColor(palette.text);
            attachChip.addView(attachText);
            attachChip.setOnClickListener(v -> {
                attachedLabel = "";
                attachedContent = "";
                render();
            });
            askCard.addView(attachChip, aclp);
        }

        LinearLayout askActions = new LinearLayout(this);
        askActions.setOrientation(LinearLayout.HORIZONTAL);
        askActions.setGravity(Gravity.CENTER_VERTICAL);
        askActions.setPadding(0, dp(8), 0, 0);

        TextView fileBtn = new TextView(this);
        fileBtn.setText("+ File");
        fileBtn.setTextSize(12.5f);
        fileBtn.setTypeface(Typeface.DEFAULT_BOLD);
        fileBtn.setTextColor(palette.text);
        fileBtn.setBackground(rounded(palette.chipBg, 8));
        fileBtn.setPadding(dp(9), dp(6), dp(9), dp(6));
        fileBtn.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("text/*");
            try {
                startActivityForResult(pick, REQ_PICK_FILE);
            } catch (Exception e) {
                Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show();
            }
        });
        askActions.addView(fileBtn);

        TextView urlBtn = new TextView(this);
        urlBtn.setText("+ URL");
        urlBtn.setTextSize(12.5f);
        urlBtn.setTypeface(Typeface.DEFAULT_BOLD);
        urlBtn.setTextColor(palette.text);
        urlBtn.setBackground(rounded(palette.chipBg, 8));
        urlBtn.setPadding(dp(9), dp(6), dp(9), dp(6));
        LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        urlLp.leftMargin = dp(6);
        urlBtn.setOnClickListener(v -> showAttachUrlDialog());
        askActions.addView(urlBtn, urlLp);

        TextView clearBtn = new TextView(this);
        clearBtn.setText("Clear");
        clearBtn.setTextSize(12.5f);
        clearBtn.setTextColor(palette.textMuted);
        clearBtn.setPadding(dp(10), dp(6), dp(8), dp(6));
        clearBtn.setOnClickListener(v -> {
            if (isStreaming) {
                cancelFlag.set(true);
                isStreaming = false;
            }
            if (tts != null) tts.stop();
            history.clear();
            boardText.setLength(0);
            boardMeta = "";
            boardError = "";
            currentPrompt = "";
            attachedLabel = "";
            attachedContent = "";
            render();
        });
        askActions.addView(clearBtn);

        View spacer = new View(this);
        askActions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        startBtn = new Button(this);
        startBtn.setAllCaps(false);
        startBtn.setTextSize(14.5f);
        startBtn.setTypeface(Typeface.DEFAULT_BOLD);
        startBtn.setTextColor(palette.accentText);
        startBtn.setBackground(rounded(palette.accent, 10));
        startBtn.setPadding(dp(20), dp(8), dp(20), dp(8));
        startBtn.setText(isStreaming ? "Stop" : "Start");
        startBtn.setOnClickListener(v -> {
            if (isStreaming) {
                cancelFlag.set(true);
                isStreaming = false;
                updateStreamingButton();
            } else {
                String text = promptInput.getText().toString().trim();
                if (!text.isEmpty()) {
                    currentPrompt = text;
                    startLesson(text);
                } else {
                    Toast.makeText(this, "Enter a question or topic first", Toast.LENGTH_SHORT).show();
                }
            }
        });
        askActions.addView(startBtn);
        askCard.addView(askActions);
        body.addView(askCard, askLp);

        // Whiteboard Output Card
        boardCardView = new LinearLayout(this);
        ((LinearLayout) boardCardView).setOrientation(LinearLayout.VERTICAL);
        GradientDrawable boardBg = rounded(palette.surface, 14);
        boardBg.setStroke(dp(1.5f), palette.border);
        boardCardView.setBackground(boardBg);
        LinearLayout.LayoutParams boardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boardLp.topMargin = dp(14);

        LinearLayout boardHeader = new LinearLayout(this);
        boardHeader.setOrientation(LinearLayout.HORIZONTAL);
        boardHeader.setGravity(Gravity.CENTER_VERTICAL);
        boardHeader.setBackgroundColor(palette.surfaceAlt);
        boardHeader.setPadding(dp(14), dp(10), dp(14), dp(10));

        TextView boardLabel = new TextView(this);
        boardLabel.setText("Whiteboard");
        boardLabel.setTextSize(13.5f);
        boardLabel.setTypeface(Typeface.DEFAULT_BOLD);
        boardLabel.setTextColor(palette.text);
        boardHeader.addView(boardLabel);

        boardMetaView = new TextView(this);
        boardMetaView.setText(boardMeta);
        boardMetaView.setTextSize(12);
        boardMetaView.setTextColor(palette.textMuted);
        boardMetaView.setPadding(dp(10), 0, 0, 0);
        boardHeader.addView(boardMetaView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView speakBtn = new TextView(this);
        speakBtn.setText("🔊 Speak");
        speakBtn.setTextSize(12.5f);
        speakBtn.setTypeface(Typeface.DEFAULT_BOLD);
        speakBtn.setTextColor(palette.text);
        speakBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        speakBtn.setOnClickListener(v -> {
            if (boardText.length() == 0) return;
            if (!ttsReady || tts == null) {
                Toast.makeText(this, "Text-to-speech not ready", Toast.LENGTH_SHORT).show();
                return;
            }
            if (tts.isSpeaking()) {
                tts.stop();
                speakBtn.setText("🔊 Speak");
            } else {
                String toRead = boardText.toString();
                if (toRead.length() > 3800) {
                    toRead = toRead.substring(0, 3800);
                }
                tts.speak(toRead, TextToSpeech.QUEUE_FLUSH, null, "ahaboard_tts");
                speakBtn.setText("🔇 Stop");
            }
        });
        boardHeader.addView(speakBtn);

        TextView copyBtn = new TextView(this);
        copyBtn.setText("Copy");
        copyBtn.setTextSize(12.5f);
        copyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        copyBtn.setTextColor(palette.text);
        copyBtn.setPadding(dp(8), dp(4), dp(4), dp(4));
        copyBtn.setOnClickListener(v -> {
            if (boardText.length() == 0) return;
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("AhaBoard Lesson", boardText.toString()));
                Toast.makeText(this, "Copied whiteboard to clipboard", Toast.LENGTH_SHORT).show();
            }
        });
        boardHeader.addView(copyBtn);
        ((LinearLayout) boardCardView).addView(boardHeader);

        boardContentView = new TextView(this);
        boardContentView.setText(boardText.toString());
        boardContentView.setTextSize(settings.getBoardTextSp());
        boardContentView.setTypeface(Typeface.MONOSPACE);
        boardContentView.setTextColor(palette.text);
        boardContentView.setLineSpacing(dp(4), 1.15f);
        boardContentView.setPadding(dp(14), dp(14), dp(14), dp(14));
        boardContentView.setTextIsSelectable(true);
        ((LinearLayout) boardCardView).addView(boardContentView);

        boardErrorView = new TextView(this);
        boardErrorView.setTextSize(13);
        boardErrorView.setTextColor(palette.error);
        boardErrorView.setPadding(dp(14), 0, dp(14), dp(12));
        boardErrorView.setText(boardError);
        boardErrorView.setVisibility(boardError.isEmpty() ? View.GONE : View.VISIBLE);
        ((LinearLayout) boardCardView).addView(boardErrorView);

        boolean showBoard = isStreaming || boardText.length() > 0 || !boardError.isEmpty();
        boardCardView.setVisibility(showBoard ? View.VISIBLE : View.GONE);
        body.addView(boardCardView, boardLp);

        // Suggestions section
        LinearLayout suggestHead = new LinearLayout(this);
        suggestHead.setOrientation(LinearLayout.HORIZONTAL);
        suggestHead.setGravity(Gravity.CENTER_VERTICAL);
        suggestHead.setPadding(0, dp(18), 0, dp(8));

        TextView suggestTitle = new TextView(this);
        suggestTitle.setText("or try one of these");
        suggestTitle.setTextSize(14);
        suggestTitle.setTypeface(Typeface.DEFAULT_BOLD);
        suggestTitle.setTextColor(palette.textMuted);
        suggestHead.addView(suggestTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView moreIdeas = new TextView(this);
        moreIdeas.setText("↻ Random idea");
        moreIdeas.setTextSize(13);
        moreIdeas.setTypeface(Typeface.DEFAULT_BOLD);
        moreIdeas.setTextColor(palette.text);
        moreIdeas.setBackground(rounded(palette.chipBg, 8));
        moreIdeas.setPadding(dp(10), dp(6), dp(10), dp(6));
        moreIdeas.setOnClickListener(v -> {
            String pick = TutorClient.SUGGESTIONS[random.nextInt(TutorClient.SUGGESTIONS.length)][1];
            currentPrompt = pick;
            if (promptInput != null) {
                promptInput.setText(pick);
            }
        });
        suggestHead.addView(moreIdeas);
        body.addView(suggestHead);

        for (String[] item : TutorClient.SUGGESTIONS) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable rowBg = rounded(palette.surface, 10);
            rowBg.setStroke(dp(1), palette.border);
            row.setBackground(rowBg);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);

            TextView subj = new TextView(this);
            subj.setText(item[0]);
            subj.setTextSize(11.5f);
            subj.setTypeface(Typeface.DEFAULT_BOLD);
            subj.setTextColor(palette.accentText);
            subj.setBackground(rounded(palette.accent, 6));
            subj.setPadding(dp(8), dp(3), dp(8), dp(3));
            row.addView(subj);

            TextView q = new TextView(this);
            q.setText(item[1]);
            q.setTextSize(14);
            q.setTextColor(palette.text);
            q.setPadding(dp(10), 0, 0, 0);
            row.addView(q, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(v -> {
                if (isStreaming) return;
                currentPrompt = item[1];
                if (promptInput != null) {
                    promptInput.setText(item[1]);
                }
                startLesson(item[1]);
            });
            body.addView(row, rlp);
        }

        boardScrollView.addView(body);
        container.addView(boardScrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return container;
    }

    private void startLesson(final String prompt) {
        cancelFlag.set(true);
        cancelFlag = new AtomicBoolean(false);
        final AtomicBoolean myCancel = cancelFlag;

        isStreaming = true;
        boardError = "";
        if (boardText.length() > 0) {
            boardText.append("\n\n────────────────────────\nFollow-up: ")
                    .append(prompt)
                    .append("\n\n");
        }
        boardMeta = TutorClient.modeLabel(currentMode) + " · connecting…";

        if (boardCardView != null) boardCardView.setVisibility(View.VISIBLE);
        if (boardErrorView != null) boardErrorView.setVisibility(View.GONE);
        if (boardMetaView != null) boardMetaView.setText(boardMeta);
        if (boardContentView != null) boardContentView.setText(boardText.toString());
        updateStreamingButton();

        final StringBuilder assistantTurn = new StringBuilder();
        final List<TutorClient.ChatTurn> historySnapshot = new ArrayList<>(history);

        io.execute(() -> TutorClient.streamLesson(
                settings,
                prompt,
                currentMode,
                attachedContent,
                historySnapshot,
                myCancel,
                new TutorClient.StreamListener() {
                    @Override
                    public void onMeta(String modelLabel, boolean isDemo) {
                        runOnUiThread(() -> {
                            boardMeta = TutorClient.modeLabel(currentMode)
                                    + " · " + modelLabel
                                    + (isDemo ? " (demo)" : "");
                            if (boardMetaView != null) boardMetaView.setText(boardMeta);
                        });
                    }

                    @Override
                    public void onDelta(String chunk) {
                        assistantTurn.append(chunk);
                        boardText.append(chunk);
                        runOnUiThread(() -> {
                            if (boardContentView != null) {
                                boardContentView.setText(boardText.toString());
                            }
                        });
                    }

                    @Override
                    public void onDone() {
                        history.add(new TutorClient.ChatTurn("user", prompt));
                        history.add(new TutorClient.ChatTurn("assistant", assistantTurn.toString()));
                        runOnUiThread(() -> {
                            isStreaming = false;
                            currentPrompt = "";
                            if (promptInput != null) promptInput.setText("");
                            updateStreamingButton();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        boardError = message;
                        runOnUiThread(() -> {
                            isStreaming = false;
                            if (boardErrorView != null) {
                                boardErrorView.setText(message);
                                boardErrorView.setVisibility(View.VISIBLE);
                            }
                            updateStreamingButton();
                        });
                    }
                }));
    }

    private void updateStreamingButton() {
        if (startBtn != null) {
            startBtn.setText(isStreaming ? "Stop" : "Start");
        }
    }

    private void showAttachUrlDialog() {
        final EditText input = styledEditText("", "https://en.wikipedia.org/wiki/...", false);
        new AlertDialog.Builder(this)
                .setTitle("Attach Webpage URL")
                .setMessage("AhaBoard will fetch the page text as reference notes for your lesson.")
                .setView(input)
                .setPositiveButton("Attach", (d, w) -> {
                    final String raw = input.getText().toString().trim();
                    if (raw.isEmpty()) return;
                    Toast.makeText(this, "Fetching URL…", Toast.LENGTH_SHORT).show();
                    io.execute(() -> {
                        try {
                            String text = TutorClient.fetchUrlText(raw);
                            runOnUiThread(() -> {
                                attachedLabel = raw;
                                attachedContent = text;
                                Toast.makeText(this, "Attached URL notes", Toast.LENGTH_SHORT).show();
                                render();
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(
                                    this, "Failed to fetch URL: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                        }
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return cursor.getString(idx);
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : "note.txt";
    }

    // --------------------------------------------------------- Settings Screen

    private View buildSettingsScreen() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(buildTopBar("API & Customization", true), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(28));

        // --- Section: Appearance & Dark Mode ---
        body.addView(sectionHeader("Appearance & Dark Mode"));

        final String[] selectedTheme = {settings.getThemeMode()};
        LinearLayout themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] themeButtons = new TextView[AppSettings.THEMES.length];
        String[] themeLabels = {"System", "Light", "Dark"};
        for (int i = 0; i < AppSettings.THEMES.length; i++) {
            final int idx = i;
            final String val = AppSettings.THEMES[i];
            TextView btn = new TextView(this);
            btn.setText(themeLabels[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(13.5f);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(10), dp(10), dp(10), dp(10));
            themeButtons[i] = btn;
            styleToggleChip(btn, val.equals(selectedTheme[0]));
            btn.setOnClickListener(v -> {
                selectedTheme[0] = val;
                settings.setThemeMode(val);
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            themeRow.addView(btn, lp);
        }
        body.addView(themeRow);

        body.addView(fieldLabel("Whiteboard Font Size"));
        final String[] selectedFont = {settings.getFontSize()};
        LinearLayout fontRow = new LinearLayout(this);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] fontButtons = new TextView[AppSettings.FONT_SIZES.length];
        String[] fontLabels = {"Small", "Medium", "Large"};
        for (int i = 0; i < AppSettings.FONT_SIZES.length; i++) {
            final int idx = i;
            final String val = AppSettings.FONT_SIZES[i];
            TextView btn = new TextView(this);
            btn.setText(fontLabels[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(13.5f);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(10), dp(9), dp(10), dp(9));
            fontButtons[i] = btn;
            styleToggleChip(btn, val.equals(selectedFont[0]));
            btn.setOnClickListener(v -> {
                selectedFont[0] = val;
                for (int j = 0; j < fontButtons.length; j++) {
                    styleToggleChip(fontButtons[j], j == idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            fontRow.addView(btn, lp);
        }
        body.addView(fontRow);

        // --- Section: AI Model API ---
        body.addView(sectionHeader("AI Model Connection (OpenAI-Compatible)"));

        final EditText baseUrlInput = styledEditText(settings.getBaseUrl(), "https://api.openai.com/v1", false);
        final EditText modelInput = styledEditText(settings.getModel(), "gpt-4o-mini", false);
        final EditText apiKeyInput = styledEditText(settings.getApiKey(), "sk-... (leave blank for Demo Mode)", true);

        // Provider presets
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        String[][] presetList = {
                {"OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"},
                {"OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"},
                {"Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"}
        };
        for (int i = 0; i < presetList.length; i++) {
            final String[] p = presetList[i];
            TextView chip = new TextView(this);
            chip.setText(p[0]);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(palette.text);
            GradientDrawable bg = rounded(palette.chipBg, 8);
            bg.setStroke(dp(1), palette.border);
            chip.setBackground(bg);
            chip.setPadding(dp(10), dp(7), dp(10), dp(7));
            chip.setOnClickListener(v -> {
                baseUrlInput.setText(p[1]);
                modelInput.setText(p[2]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            presets.addView(chip, lp);
        }
        body.addView(presets);

        body.addView(fieldLabel("API Base URL"));
        body.addView(baseUrlInput);

        body.addView(fieldLabel("API Key (stored locally on device)"));
        body.addView(apiKeyInput);

        final boolean[] keyVisible = {false};
        TextView toggleKey = new TextView(this);
        toggleKey.setText("Show API key");
        toggleKey.setTextSize(12.5f);
        toggleKey.setTextColor(palette.textMuted);
        toggleKey.setPadding(dp(2), dp(6), dp(8), dp(4));
        toggleKey.setOnClickListener(v -> {
            keyVisible[0] = !keyVisible[0];
            apiKeyInput.setInputType(keyVisible[0]
                    ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
            apiKeyInput.setSelection(apiKeyInput.getText().length());
            toggleKey.setText(keyVisible[0] ? "Hide API key" : "Show API key");
        });
        body.addView(toggleKey);

        body.addView(fieldLabel("Model Name"));
        body.addView(modelInput);

        final TextView testResult = new TextView(this);
        testResult.setTextSize(13);
        testResult.setPadding(0, dp(8), 0, dp(4));
        testResult.setVisibility(View.GONE);

        Button testBtn = new Button(this);
        testBtn.setText("Test API Connection");
        testBtn.setAllCaps(false);
        testBtn.setTextSize(14);
        testBtn.setTypeface(Typeface.DEFAULT_BOLD);
        testBtn.setTextColor(palette.text);
        GradientDrawable testBg = rounded(palette.chipBg, 10);
        testBg.setStroke(dp(1), palette.border);
        testBtn.setBackground(testBg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        tlp.topMargin = dp(10);
        testBtn.setOnClickListener(v -> {
            testBtn.setEnabled(false);
            testResult.setVisibility(View.VISIBLE);
            testResult.setTextColor(palette.textMuted);
            testResult.setText("Testing connection…");
            final String u = baseUrlInput.getText().toString();
            final String k = apiKeyInput.getText().toString();
            final String m = modelInput.getText().toString();
            io.execute(() -> {
                String err = TutorClient.testConnection(u, k, m);
                runOnUiThread(() -> {
                    testBtn.setEnabled(true);
                    if (err == null) {
                        testResult.setTextColor(palette.success);
                        testResult.setText("✓ Connection successful!");
                    } else {
                        testResult.setTextColor(palette.error);
                        testResult.setText("✗ " + err);
                    }
                });
            });
        });
        body.addView(testBtn, tlp);
        body.addView(testResult);

        // --- Section: Tutor Customization ---
        body.addView(sectionHeader("Tutor Customization"));

        body.addView(fieldLabel("Response Language"));
        final Spinner langSpinner = new Spinner(this);
        ArrayAdapter<String> langAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, AppSettings.LANGUAGES);
        langSpinner.setAdapter(langAdapter);
        for (int i = 0; i < AppSettings.LANGUAGES.length; i++) {
            if (AppSettings.LANGUAGES[i].equals(settings.getLanguage())) {
                langSpinner.setSelection(i);
                break;
            }
        }
        GradientDrawable spinBg = rounded(palette.surface, 10);
        spinBg.setStroke(dp(1), palette.border);
        langSpinner.setBackground(spinBg);
        langSpinner.setPadding(dp(8), dp(4), dp(8), dp(4));
        body.addView(langSpinner);

        final float[] tempValue = {settings.getTemperature()};
        final TextView tempLabel = fieldLabel(String.format(Locale.US, "Creativity (Temperature): %.1f", tempValue[0]));
        body.addView(tempLabel);

        SeekBar tempBar = new SeekBar(this);
        tempBar.setMax(15); // 0.0 to 1.5
        tempBar.setProgress(Math.round(tempValue[0] * 10));
        tempBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tempValue[0] = progress / 10.0f;
                tempLabel.setText(String.format(Locale.US, "Creativity (Temperature): %.1f", tempValue[0]));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        body.addView(tempBar);

        body.addView(fieldLabel("Custom Tutor Instructions (Optional)"));
        final EditText customPromptInput = styledEditText(
                settings.getCustomPrompt(),
                "e.g., 'Explain like I am in 10th grade' or 'Always include a real-world analogy'",
                false);
        customPromptInput.setSingleLine(false);
        customPromptInput.setMinLines(2);
        customPromptInput.setMaxLines(4);
        body.addView(customPromptInput);

        // --- Section: App Updates ---
        body.addView(sectionHeader("App Updates"));

        TextView versionInfo = new TextView(this);
        versionInfo.setText("Installed version: v" + AppUpdater.getCurrentVersionName(this)
                + " (build " + AppUpdater.getCurrentVersionCode(this) + ")");
        versionInfo.setTextSize(13);
        versionInfo.setTextColor(palette.textMuted);
        versionInfo.setPadding(0, 0, 0, dp(6));
        body.addView(versionInfo);

        body.addView(fieldLabel("Update Manifest URL (JSON)"));
        final EditText updateUrlInput = styledEditText(
                settings.getUpdateUrl(),
                "https://example.com/ahaboard-update.json",
                false);
        body.addView(updateUrlInput);

        final TextView updateStatus = new TextView(this);
        updateStatus.setTextSize(13);
        updateStatus.setPadding(0, dp(8), 0, dp(4));
        updateStatus.setVisibility(View.GONE);

        final Button installUpdateBtn = new Button(this);
        installUpdateBtn.setText("Download & Install Update");
        installUpdateBtn.setAllCaps(false);
        installUpdateBtn.setTextSize(14);
        installUpdateBtn.setTypeface(Typeface.DEFAULT_BOLD);
        installUpdateBtn.setTextColor(palette.accentText);
        installUpdateBtn.setBackground(rounded(palette.accent, 10));
        installUpdateBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams iulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        iulp.topMargin = dp(8);

        Button checkUpdateBtn = new Button(this);
        checkUpdateBtn.setText("Check for Updates");
        checkUpdateBtn.setAllCaps(false);
        checkUpdateBtn.setTextSize(14);
        checkUpdateBtn.setTypeface(Typeface.DEFAULT_BOLD);
        checkUpdateBtn.setTextColor(palette.text);
        GradientDrawable ubg = rounded(palette.chipBg, 10);
        ubg.setStroke(dp(1), palette.border);
        checkUpdateBtn.setBackground(ubg);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        ulp.topMargin = dp(10);

        checkUpdateBtn.setOnClickListener(v -> {
            String url = updateUrlInput.getText().toString().trim();
            settings.setUpdateUrl(url);
            checkUpdateBtn.setEnabled(false);
            installUpdateBtn.setVisibility(View.GONE);
            updateStatus.setVisibility(View.VISIBLE);
            updateStatus.setTextColor(palette.textMuted);
            updateStatus.setText("Checking for updates…");
            io.execute(() -> {
                AppUpdater.UpdateResult res = AppUpdater.checkForUpdate(MainActivity.this, url);
                runOnUiThread(() -> {
                    checkUpdateBtn.setEnabled(true);
                    if (res.error != null) {
                        updateStatus.setTextColor(palette.error);
                        updateStatus.setText("✗ " + res.error);
                    } else if (res.hasUpdate) {
                        updateStatus.setTextColor(palette.success);
                        String msg = "✓ Update available: v" + res.remoteName
                                + " (build " + res.remoteCode + ")";
                        if (!res.notes.isEmpty()) {
                            msg += "\n" + res.notes;
                        }
                        updateStatus.setText(msg);
                        installUpdateBtn.setVisibility(View.VISIBLE);
                        installUpdateBtn.setOnClickListener(iv -> {
                            installUpdateBtn.setEnabled(false);
                            installUpdateBtn.setText("Downloading…");
                            io.execute(() -> AppUpdater.downloadAndPrepareInstall(
                                    MainActivity.this,
                                    res.apkUrl,
                                    new AppUpdater.DownloadCallback() {
                                        @Override
                                        public void onProgress(int percent) {
                                            runOnUiThread(() -> installUpdateBtn.setText(
                                                    "Downloading… " + percent + "%"));
                                        }

                                        @Override
                                        public void onReady(android.content.Intent installIntent) {
                                            runOnUiThread(() -> {
                                                installUpdateBtn.setEnabled(true);
                                                installUpdateBtn.setText("Download & Install Update");
                                                try {
                                                    startActivity(installIntent);
                                                } catch (Exception ex) {
                                                    updateStatus.setTextColor(palette.error);
                                                    updateStatus.setText("Could not launch installer: "
                                                            + ex.getMessage());
                                                }
                                            });
                                        }

                                        @Override
                                        public void onError(String message) {
                                            runOnUiThread(() -> {
                                                installUpdateBtn.setEnabled(true);
                                                installUpdateBtn.setText("Download & Install Update");
                                                updateStatus.setTextColor(palette.error);
                                                updateStatus.setText("✗ " + message);
                                            });
                                        }
                                    }));
                        });
                    } else {
                        updateStatus.setTextColor(palette.success);
                        updateStatus.setText("✓ You are on the latest version (v"
                                + AppUpdater.getCurrentVersionName(MainActivity.this) + ").");
                    }
                });
            });
        });

        body.addView(checkUpdateBtn, ulp);
        body.addView(updateStatus);
        body.addView(installUpdateBtn, iulp);

        // Save button
        Button saveBtn = new Button(this);
        saveBtn.setText("Save Settings");
        saveBtn.setAllCaps(false);
        saveBtn.setTextSize(15.5f);
        saveBtn.setTypeface(Typeface.DEFAULT_BOLD);
        saveBtn.setTextColor(palette.accentText);
        saveBtn.setBackground(rounded(palette.accent, 12));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        slp.topMargin = dp(20);
        saveBtn.setOnClickListener(v -> {
            settings.setBaseUrl(baseUrlInput.getText().toString());
            settings.setApiKey(apiKeyInput.getText().toString());
            settings.setModel(modelInput.getText().toString());
            settings.setLanguage((String) langSpinner.getSelectedItem());
            settings.setThemeMode(selectedTheme[0]);
            settings.setFontSize(selectedFont[0]);
            settings.setTemperature(tempValue[0]);
            settings.setCustomPrompt(customPromptInput.getText().toString());
            settings.setUpdateUrl(updateUrlInput.getText().toString());
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show();
            currentScreen = SCREEN_BOARD;
            render();
        });
        body.addView(saveBtn, slp);

        Button resetBtn = new Button(this);
        resetBtn.setText("Reset to Defaults");
        resetBtn.setAllCaps(false);
        resetBtn.setTextSize(14);
        resetBtn.setTextColor(palette.error);
        GradientDrawable rbg = rounded(palette.surface, 12);
        rbg.setStroke(dp(1), palette.border);
        resetBtn.setBackground(rbg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        rlp.topMargin = dp(10);
        resetBtn.setOnClickListener(v -> {
            settings.resetDefaults();
            Toast.makeText(this, "Defaults restored", Toast.LENGTH_SHORT).show();
            render();
        });
        body.addView(resetBtn, rlp);

        scroll.addView(body);
        container.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return container;
    }

    // ------------------------------------------------------------ Guide Screen

    private View buildGuideScreen() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(buildTopBar("Guide & FAQ", true), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(28));

        body.addView(sectionHeader("How AhaBoard Works"));
        body.addView(infoCard(
                "3 Learning Modes",
                "• Topic: Builds up an idea from first principles with a worked example.\n"
                        + "• Exam Prep: Covers key points, flags classic traps, and quizzes you.\n"
                        + "• Homework: Never dumps the answer—gives one hint at a time and checks your steps."));
        body.addView(infoCard(
                "Subjects",
                "Math, Physics, Chemistry, Biology, Astronomy, History, and more. Ask follow-up questions on the same board to explore another angle."));

        body.addView(sectionHeader("FAQ"));
        body.addView(infoCard(
                "How do I connect my own AI model?",
                "Open 'API & Settings' from the top bar, pick a preset (OpenAI, OpenRouter, Groq) or enter any OpenAI-compatible Base URL, paste your API key, and tap Save."));
        body.addView(infoCard(
                "Can I use it without an API key?",
                "Yes. When the API key is blank, AhaBoard runs in Demo Mode so you can preview the whiteboard flow offline."));
        body.addView(infoCard(
                "Where is my API key stored?",
                "Your API key and preferences are stored only on your device in Android SharedPreferences and sent directly to the endpoint you configure."));

        scroll.addView(body);
        container.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return container;
    }

    private LinearLayout infoCard(String title, String content) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = rounded(palette.surface, 12);
        bg.setStroke(dp(1), palette.border);
        card.setBackground(bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(palette.text);
        card.addView(t);

        TextView c = new TextView(this);
        c.setText(content);
        c.setTextSize(13.5f);
        c.setTextColor(palette.textMuted);
        c.setPadding(0, dp(6), 0, 0);
        c.setLineSpacing(dp(2), 1.15f);
        card.addView(c);
        return card;
    }

    // ------------------------------------------------------------- UI Helpers

    private TextView sectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(16.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(palette.text);
        tv.setPadding(0, dp(16), 0, dp(8));
        return tv;
    }

    private TextView fieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(palette.textMuted);
        tv.setPadding(0, dp(12), 0, dp(6));
        return tv;
    }

    private EditText styledEditText(String initial, String hint, boolean password) {
        EditText et = new EditText(this);
        et.setText(initial);
        et.setHint(hint);
        et.setHintTextColor(palette.textMuted);
        et.setTextColor(palette.text);
        et.setTextSize(14.5f);
        et.setSingleLine(true);
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            et.setInputType(InputType.TYPE_CLASS_TEXT);
        }
        GradientDrawable bg = rounded(palette.surface, 10);
        bg.setStroke(dp(1), palette.border);
        et.setBackground(bg);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        return et;
    }

    private void styleToggleChip(TextView btn, boolean selected) {
        btn.setTextColor(selected ? palette.accentText : palette.text);
        GradientDrawable bg = rounded(selected ? palette.accent : palette.chipBg, 10);
        if (!selected) {
            bg.setStroke(dp(1), palette.border);
        }
        btn.setBackground(bg);
    }

    private int dp(float value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }
}
