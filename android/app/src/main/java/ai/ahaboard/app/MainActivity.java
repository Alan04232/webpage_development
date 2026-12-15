package ai.ahaboard.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Standalone native AhaBoard Android app:
 * - Handwritten Canvas Whiteboard + computed graphs + box/arrow diagrams
 * - Grounded Wikipedia & DuckDuckGo research before teaching
 * - Internal Teacher's Notes + synchronized TextToSpeech voice + Mic interruption
 * - OpenAI-compatible API setup, Dark Mode, and In-App APK Updates
 */
public class MainActivity extends Activity {

    private static final int SCREEN_BOARD = 0;
    private static final int SCREEN_SETTINGS = 1;
    private static final int SCREEN_GUIDE = 2;
    private static final int REQ_PICK_FILE = 1001;
    private static final int REQ_AUDIO_PERM = 1002;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<TutorClient.ChatTurn> history = new ArrayList<>();
    private final List<String> lastSources = new ArrayList<>();

    private AppSettings settings;
    private ThemePalette palette;
    private FrameLayout root;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SpeechRecognizer speechRecognizer;
    private boolean isListening = false;

    private int currentScreen = SCREEN_BOARD;
    private String currentMode = TutorClient.MODE_TOPIC;
    private String currentPrompt = "";
    private String attachedLabel = "";
    private String attachedContent = "";
    private String teacherNotes = "";
    private String boardMeta = "";
    private String boardError = "";
    private boolean isStreaming = false;
    private AtomicBoolean cancelFlag = new AtomicBoolean(false);

    // Persistent whiteboard view so pen animations & drawn items survive re-renders
    private WhiteboardView whiteboardView;
    private TextView boardMetaView;
    private TextView boardErrorView;
    private TextView sourcesBtn;
    private TextView notesBtn;
    private Button startBtn;
    private TextView micBtn;
    private ScrollView boardScrollView;
    private EditText promptInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new AppSettings(this);
        root = new FrameLayout(this);
        setContentView(root);
        whiteboardView = new WhiteboardView(this);
        tts = new TextToSpeech(this, status -> {
            ttsReady = (status == TextToSpeech.SUCCESS);
            if (ttsReady && tts != null) {
                tts.setSpeechRate(0.98f);
                tts.setPitch(1.0f);
                applyTtsLanguage();
            }
        });
        render();
        if (settings.updateCheckDue()) {
            // A slow update server must not block teaching or file imports.
            new Thread(() -> {
                AppUpdater.UpdateResult result = AppUpdater.checkForUpdate(this, settings.getUpdateUrl());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || result.error != null) return;
                    settings.markUpdateChecked();
                    if (!result.hasUpdate || !settings.checkOnStartup()
                            || currentScreen != SCREEN_BOARD || isStreaming) return;
                    new AlertDialog.Builder(this)
                            .setTitle("AhaBoard " + result.remoteName + " available")
                            .setMessage(result.notes)
                            .setNegativeButton("Later", null)
                            .setPositiveButton("View update", (d, which) -> {
                                showUpdate = true;
                                currentScreen = SCREEN_SETTINGS;
                                render();
                            }).show();
                });
            }, "update-check").start();
        }
    }

    private boolean showUpdate;

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            io.execute(() -> {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    if (is == null) return;
                    String name = queryDisplayName(uri);
                    String mime = getContentResolver().getType(uri);
                    boolean isPdf = (mime != null && mime.toLowerCase(Locale.US).contains("pdf"))
                            || name.toLowerCase(Locale.US).endsWith(".pdf");

                    final String extracted;
                    if (isPdf) {
                        extracted = PdfExtractor.extractText(is, 6000);
                        if (extracted.isEmpty()) {
                            runOnUiThread(() -> Toast.makeText(
                                    this,
                                    "PDF has no selectable text (may be scanned images).",
                                    Toast.LENGTH_LONG).show());
                            return;
                        }
                    } else {
                        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null && sb.length() < 6000) {
                            sb.append(line).append("\n");
                        }
                        extracted = sb.toString().trim();
                    }

                    if (extracted.isEmpty()) {
                        runOnUiThread(() -> Toast.makeText(
                                this, "Selected file is empty.", Toast.LENGTH_SHORT).show());
                        return;
                    }

                    runOnUiThread(() -> {
                        attachedLabel = name + " (" + extracted.length() + " chars)";
                        attachedContent = extracted;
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
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERM && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startVoiceInput();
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
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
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
        whiteboardView.applyTheme(palette, settings.getBoardTextSp());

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

        TextView brand = new TextView(this);
        brand.setText(subtitle == null ? "ahaboard." : subtitle);
        brand.setTextSize(19);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setTextColor(palette.topBarText);
        bar.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!showBack) {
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
        tv.setBackground(rounded(0x22FFFFFF, 8));
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        return tv;
    }

    // ------------------------------------------------------------ Board Screen

    private View buildBoardScreen() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(buildTopBar(null, false), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Mode tabs + status bar
        LinearLayout topControls = new LinearLayout(this);
        topControls.setOrientation(LinearLayout.VERTICAL);
        topControls.setPadding(dp(14), dp(10), dp(14), dp(8));

        LinearLayout modesRow = new LinearLayout(this);
        modesRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] modeIds = {TutorClient.MODE_TOPIC, TutorClient.MODE_EXAM, TutorClient.MODE_HOMEWORK};
        for (int i = 0; i < modeIds.length; i++) {
            final String modeId = modeIds[i];
            boolean selected = modeId.equals(currentMode);
            TextView tab = new TextView(this);
            tab.setText(TutorClient.modeLabel(modeId));
            tab.setTextSize(13);
            tab.setTypeface(Typeface.DEFAULT_BOLD);
            tab.setGravity(Gravity.CENTER);
            tab.setTextColor(selected ? palette.accentText : palette.text);
            GradientDrawable tabBg = rounded(selected ? palette.accent : palette.chipBg, 10);
            if (!selected) tabBg.setStroke(dp(1), palette.border);
            tab.setBackground(tabBg);
            tab.setPadding(dp(10), dp(8), dp(10), dp(8));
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
        topControls.addView(modesRow);

        TextView connStatus = new TextView(this);
        String statusText = (settings.hasApiKey() ? settings.getModel() : "No API key — tap API & Settings")
                + " · " + settings.getLanguage()
                + (settings.isWebResearchEnabled() ? " · Web Research On" : "");
        connStatus.setText(statusText);
        connStatus.setTextSize(11.5f);
        connStatus.setTextColor(settings.hasApiKey() ? palette.success : palette.error);
        connStatus.setPadding(dp(2), dp(6), 0, 0);
        connStatus.setOnClickListener(v -> {
            currentScreen = SCREEN_SETTINGS;
            render();
        });
        topControls.addView(connStatus);
        container.addView(topControls);

        // Whiteboard Canvas Area (takes all remaining vertical space)
        LinearLayout boardCard = new LinearLayout(this);
        boardCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable boardBg = rounded(palette.surface, 14);
        boardBg.setStroke(dp(1.5f), palette.border);
        boardCard.setBackground(boardBg);
        LinearLayout.LayoutParams boardCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        boardCardLp.setMargins(dp(14), 0, dp(14), dp(8));

        LinearLayout boardHeader = new LinearLayout(this);
        boardHeader.setOrientation(LinearLayout.HORIZONTAL);
        boardHeader.setGravity(Gravity.CENTER_VERTICAL);
        boardHeader.setBackgroundColor(palette.surfaceAlt);
        boardHeader.setPadding(dp(12), dp(8), dp(10), dp(8));

        boardMetaView = new TextView(this);
        boardMetaView.setText(boardMeta.isEmpty() ? "Whiteboard ready" : boardMeta);
        boardMetaView.setTextSize(12);
        boardMetaView.setTypeface(Typeface.DEFAULT_BOLD);
        boardMetaView.setTextColor(palette.textMuted);
        boardHeader.addView(boardMetaView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sourcesBtn = smallActionChip("Sources");
        sourcesBtn.setVisibility(lastSources.isEmpty() ? View.GONE : View.VISIBLE);
        sourcesBtn.setOnClickListener(v -> showTextDialog("Verified Sources", android.text.TextUtils.join("\n• ", lastSources)));
        boardHeader.addView(sourcesBtn);

        notesBtn = smallActionChip("Notes");
        notesBtn.setVisibility(teacherNotes.isEmpty() ? View.GONE : View.VISIBLE);
        notesBtn.setOnClickListener(v -> showTextDialog("Teacher's Notes (Lesson Plan)", teacherNotes));
        boardHeader.addView(notesBtn);

        TextView stopBtn = smallActionChip("⏹ Stop");
        stopBtn.setTextColor(palette.error);
        stopBtn.setOnClickListener(v -> {
            cancelFlag.set(true);
            isStreaming = false;
            if (tts != null) tts.stop();
            updateStreamingButton();
            Toast.makeText(this, "Stopped", Toast.LENGTH_SHORT).show();
        });
        boardHeader.addView(stopBtn);

        TextView voiceToggle = smallActionChip(settings.isAutoSpeakEnabled() ? "🔊 Voice" : "🔇 Muted");
        voiceToggle.setOnClickListener(v -> {
            boolean next = !settings.isAutoSpeakEnabled();
            settings.setAutoSpeakEnabled(next);
            if (!next && tts != null) tts.stop();
            voiceToggle.setText(next ? "🔊 Voice" : "🔇 Muted");
        });
        boardHeader.addView(voiceToggle);

        TextView copyBtn = smallActionChip("Copy");
        copyBtn.setOnClickListener(v -> {
            String txt = whiteboardView.exportPlainText();
            if (txt.isEmpty()) return;
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("AhaBoard Lesson", txt));
                Toast.makeText(this, "Copied whiteboard", Toast.LENGTH_SHORT).show();
            }
        });
        boardHeader.addView(copyBtn);
        boardCard.addView(boardHeader);

        boardErrorView = new TextView(this);
        boardErrorView.setTextSize(13);
        boardErrorView.setTextColor(palette.error);
        boardErrorView.setPadding(dp(12), dp(6), dp(12), dp(6));
        boardErrorView.setText(boardError);
        boardErrorView.setVisibility(boardError.isEmpty() ? View.GONE : View.VISIBLE);
        boardCard.addView(boardErrorView);

        boardScrollView = new ScrollView(this);
        if (whiteboardView.getParent() instanceof ViewGroup) {
            ((ViewGroup) whiteboardView.getParent()).removeView(whiteboardView);
        }
        boardScrollView.addView(whiteboardView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        boardCard.addView(boardScrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        container.addView(boardCard, boardCardLp);

        // Bottom Ask / Voice Composer
        LinearLayout askCard = new LinearLayout(this);
        askCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable askBg = rounded(palette.surface, 14);
        askBg.setStroke(dp(1.5f), palette.border);
        askCard.setBackground(askBg);
        askCard.setPadding(dp(12), dp(8), dp(12), dp(10));
        LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        askLp.setMargins(dp(14), 0, dp(14), dp(12));

        if (!attachedLabel.isEmpty()) {
            TextView attachChip = new TextView(this);
            attachChip.setText("Attached: " + attachedLabel + "  ✕");
            attachChip.setTextSize(12);
            attachChip.setTextColor(palette.text);
            attachChip.setBackground(rounded(palette.chipBg, 8));
            attachChip.setPadding(dp(10), dp(4), dp(10), dp(4));
            attachChip.setOnClickListener(v -> {
                attachedLabel = "";
                attachedContent = "";
                render();
            });
            askCard.addView(attachChip);
        }

        promptInput = new EditText(this);
        promptInput.setText(currentPrompt);
        promptInput.setHint(TutorClient.modePlaceholder(currentMode));
        promptInput.setHintTextColor(palette.textMuted);
        promptInput.setTextColor(palette.text);
        promptInput.setTextSize(15);
        promptInput.setMinLines(1);
        promptInput.setMaxLines(4);
        promptInput.setBackground(null);
        askCard.addView(promptInput);

        LinearLayout askActions = new LinearLayout(this);
        askActions.setOrientation(LinearLayout.HORIZONTAL);
        askActions.setGravity(Gravity.CENTER_VERTICAL);
        askActions.setPadding(0, dp(6), 0, 0);

        TextView fileBtn = toolChip("+ File / PDF");
        fileBtn.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "text/*"});
            try {
                startActivityForResult(pick, REQ_PICK_FILE);
            } catch (Exception e) {
                Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show();
            }
        });
        askActions.addView(fileBtn);

        TextView urlBtn = toolChip("+ URL");
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uLp.leftMargin = dp(6);
        urlBtn.setOnClickListener(v -> showAttachUrlDialog());
        askActions.addView(urlBtn, uLp);

        TextView clearBtn = toolChip("Clear");
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.leftMargin = dp(6);
        clearBtn.setOnClickListener(v -> {
            cancelFlag.set(true);
            isStreaming = false;
            if (tts != null) tts.stop();
            history.clear();
            lastSources.clear();
            teacherNotes = "";
            boardMeta = "";
            boardError = "";
            currentPrompt = "";
            attachedLabel = "";
            attachedContent = "";
            whiteboardView.clear();
            render();
        });
        askActions.addView(clearBtn, cLp);

        View spacer = new View(this);
        askActions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        micBtn = toolChip(isListening ? "Listening…" : "🎙️ Speak");
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.rightMargin = dp(6);
        micBtn.setOnClickListener(v -> {
            if (tts != null) tts.stop();
            if (isStreaming) {
                cancelFlag.set(true);
                isStreaming = false;
                updateStreamingButton();
            }
            handleMicClick();
        });
        askActions.addView(micBtn, mLp);

        startBtn = new Button(this);
        startBtn.setAllCaps(false);
        startBtn.setTextSize(14);
        startBtn.setTypeface(Typeface.DEFAULT_BOLD);
        startBtn.setTextColor(palette.accentText);
        startBtn.setBackground(rounded(palette.accent, 10));
        startBtn.setPadding(dp(18), dp(6), dp(18), dp(6));
        startBtn.setText(isStreaming ? "Stop" : "Teach");
        startBtn.setOnClickListener(v -> {
            if (isStreaming) {
                cancelFlag.set(true);
                isStreaming = false;
                if (tts != null) tts.stop();
                updateStreamingButton();
            } else {
                String text = promptInput.getText().toString().trim();
                if (!text.isEmpty()) {
                    currentPrompt = text;
                    startLesson(text);
                } else {
                    Toast.makeText(this, "Ask a question or tap Speak", Toast.LENGTH_SHORT).show();
                }
            }
        });
        askActions.addView(startBtn);
        askCard.addView(askActions);
        container.addView(askCard, askLp);

        return container;
    }

    private TextView smallActionChip(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(palette.text);
        tv.setPadding(dp(7), dp(4), dp(7), dp(4));
        return tv;
    }

    private TextView toolChip(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(palette.text);
        tv.setBackground(rounded(palette.chipBg, 8));
        tv.setPadding(dp(9), dp(6), dp(9), dp(6));
        return tv;
    }

    private void startLesson(final String prompt) {
        cancelFlag.set(true);
        cancelFlag = new AtomicBoolean(false);
        final AtomicBoolean myCancel = cancelFlag;

        if (tts != null) tts.stop();
        isStreaming = true;
        boardError = "";
        teacherNotes = "";
        lastSources.clear();

        if (!whiteboardView.isEmpty()) {
            whiteboardView.addDivider();
        }
        boardMeta = TutorClient.modeLabel(currentMode) + (settings.isWebResearchEnabled() ? " · researching…" : " · preparing…");
        if (boardMetaView != null) boardMetaView.setText(boardMeta);
        if (boardErrorView != null) boardErrorView.setVisibility(View.GONE);
        if (sourcesBtn != null) sourcesBtn.setVisibility(View.GONE);
        if (notesBtn != null) notesBtn.setVisibility(View.GONE);
        updateStreamingButton();

        final List<TutorClient.ChatTurn> historySnapshot = new ArrayList<>(history);

        final String lessonMode = currentMode;
        final String lessonAttachment = attachedContent;
        io.execute(() -> TutorClient.streamLesson(
                settings,
                prompt,
                lessonMode,
                lessonAttachment,
                historySnapshot,
                myCancel,
                new TutorClient.StreamListener() {
                    @Override
                    public void onMeta(String modelLabel) {
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            boardMeta = TutorClient.modeLabel(lessonMode) + " · " + modelLabel;
                            if (boardMetaView != null) boardMetaView.setText(boardMeta);
                        });
                    }

                    @Override
                    public void onSources(List<String> sources) {
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            lastSources.clear();
                            lastSources.addAll(sources);
                            if (sourcesBtn != null && !lastSources.isEmpty()) {
                                sourcesBtn.setVisibility(View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onNotes(String notes) {
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            teacherNotes = notes;
                            if (notesBtn != null && !teacherNotes.isEmpty()) {
                                notesBtn.setVisibility(View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onBoardCommand(int type, String payload) {
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            if (type == WhiteboardView.TYPE_HEADER) whiteboardView.addHeader(payload);
                            else if (type == WhiteboardView.TYPE_GRAPH) whiteboardView.addGraph(payload);
                            else if (type == WhiteboardView.TYPE_DIAGRAM) whiteboardView.addDiagram(payload);
                            else whiteboardView.addWrite(payload);
                            scrollBoardToBottom();
                        });
                    }

                    @Override
                    public void onSpeak(String text) {
                        final String spoken = cleanForSpeech(text);
                        if (spoken.isEmpty()) return;
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            if (!settings.isAutoSpeakEnabled() || !ttsReady || tts == null) {
                                whiteboardView.addWrite(text);
                                scrollBoardToBottom();
                                return;
                            }
                            applyTtsLanguage();
                            tts.speak(spoken, TextToSpeech.QUEUE_ADD, null, "aha_step");
                        });
                    }

                    @Override
                    public void onDone(String rawAssistantText) {
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            history.add(new TutorClient.ChatTurn("user", prompt));
                            history.add(new TutorClient.ChatTurn("assistant", rawAssistantText));
                            isStreaming = false;
                            if (promptInput != null && prompt.equals(promptInput.getText().toString().trim())) {
                                currentPrompt = "";
                                promptInput.setText("");
                            }
                            boardMeta = TutorClient.modeLabel(lessonMode) + " · " + settings.getModel() + " · Done";
                            if (boardMetaView != null) boardMetaView.setText(boardMeta);
                            updateStreamingButton();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (myCancel.get()) return;
                            boardError = message;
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

    private void scrollBoardToBottom() {
        if (boardScrollView != null) {
            boardScrollView.post(() -> boardScrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void updateStreamingButton() {
        if (startBtn != null) {
            startBtn.setText(isStreaming ? "Stop" : "Teach");
        }
    }

    private void applyTtsLanguage() {
        if (!ttsReady || tts == null) return;
        String lang = settings.getLanguage();
        Locale loc = Locale.US;
        if ("Chinese".equals(lang)) loc = Locale.SIMPLIFIED_CHINESE;
        else if ("Spanish".equals(lang)) loc = new Locale("es", "ES");
        else if ("French".equals(lang)) loc = Locale.FRENCH;
        else if ("German".equals(lang)) loc = Locale.GERMAN;
        else if ("Italian".equals(lang)) loc = Locale.ITALIAN;
        else if ("Portuguese".equals(lang)) loc = new Locale("pt", "BR");
        else if ("Japanese".equals(lang)) loc = Locale.JAPANESE;
        else if ("Korean".equals(lang)) loc = Locale.KOREAN;
        else if ("Malay".equals(lang)) loc = new Locale("ms", "MY");
        tts.setLanguage(loc);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                Voice best = null;
                int bestScore = -1;
                if (tts.getVoices() != null) {
                    for (Voice v : tts.getVoices()) {
                        if (v.getLocale() != null
                                && v.getLocale().getLanguage().equals(loc.getLanguage())) {
                            int score = v.getQuality() - (v.isNetworkConnectionRequired() ? 50 : 0);
                            if (v.getLocale().getCountry().equals(loc.getCountry())) {
                                score += 100;
                            }
                            if (score > bestScore) {
                                bestScore = score;
                                best = v;
                            }
                        }
                    }
                }
                if (best != null) {
                    tts.setVoice(best);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static String cleanForSpeech(String text) {
        if (text == null) return "";
        return text.replace("https://", " ")
                .replace("http://", " ")
                .replace("->", " to ")
                .replace("!=", " is not equal to ")
                .replace("=", " equals ")
                .replace("^2", " squared ")
                .replace("^3", " cubed ")
                .replace("|", ", ")
                .replace("*", "")
                .replace("`", "")
                .replace("[", "")
                .replace("]", "")
                .replace("_", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    // ------------------------------------------------------------ Voice Input

    private void handleMicClick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
            return;
        }
        startVoiceInput();
    }

    private void startVoiceInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition not available on this device", Toast.LENGTH_SHORT).show();
            return;
        }
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    isListening = true;
                    if (micBtn != null) micBtn.setText("Listening…");
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    isListening = false;
                    if (micBtn != null) micBtn.setText("🎙️ Speak");
                }
                @Override public void onError(int error) {
                    isListening = false;
                    if (micBtn != null) micBtn.setText("🎙️ Speak");
                    Toast.makeText(MainActivity.this, "Didn't catch that, try again", Toast.LENGTH_SHORT).show();
                }
                @Override public void onResults(Bundle results) {
                    isListening = false;
                    if (micBtn != null) micBtn.setText("🎙️ Speak");
                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) {
                        String spoken = matches.get(0).trim();
                        if (!spoken.isEmpty()) {
                            currentPrompt = spoken;
                            if (promptInput != null) promptInput.setText(spoken);
                            startLesson(spoken);
                        }
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {}
                @Override public void onEvent(int eventType, Bundle params) {}
            });
        }
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        speechRecognizer.startListening(intent);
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

        final EditText baseUrlInput = styledEditText(settings.getBaseUrl(), AppSettings.DEFAULT_BASE_URL, false);
        final EditText modelInput = styledEditText(settings.getModel(), AppSettings.DEFAULT_MODEL, false);
        final EditText apiKeyInput = styledEditText(settings.getApiKey(), "sk-...", true);

        // --- Appearance & Dark Mode ---
        body.addView(sectionHeader("Appearance & Dark Mode"));

        final String[] selectedTheme = {settings.getThemeMode()};
        LinearLayout themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] themeLabels = {"System", "Light", "Dark"};
        for (int i = 0; i < AppSettings.THEMES.length; i++) {
            final String val = AppSettings.THEMES[i];
            TextView btn = new TextView(this);
            btn.setText(themeLabels[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(13.5f);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(10), dp(10), dp(10), dp(10));
            styleToggleChip(btn, val.equals(selectedTheme[0]));
            btn.setOnClickListener(v -> {
                settings.setBaseUrl(baseUrlInput.getText().toString());
                settings.setApiKey(apiKeyInput.getText().toString());
                settings.setModel(modelInput.getText().toString());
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

        // --- AI Model API ---
        body.addView(sectionHeader("AI Model Connection (OpenAI-Compatible)"));

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        String[][] presetList = {
                {"OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"},
                {"OpenRouter", AppSettings.DEFAULT_BASE_URL, AppSettings.DEFAULT_MODEL},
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
                if (!AppSettings.cleanBaseUrl(baseUrlInput.getText().toString()).equals(p[1])) {
                    apiKeyInput.setText("");
                }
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
            // Save API fields immediately so they are never lost
            settings.setBaseUrl(u);
            settings.setApiKey(k);
            settings.setModel(m);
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

        // --- Tutor Customization ---
        body.addView(sectionHeader("Tutor, Research & Voice"));

        final CheckBox researchCheck = new CheckBox(this);
        researchCheck.setText("Ground answers with Wikipedia, DuckDuckGo & KTU Notes");
        researchCheck.setChecked(settings.isWebResearchEnabled());
        researchCheck.setTextColor(palette.text);
        researchCheck.setTextSize(13.5f);
        body.addView(researchCheck);

        final CheckBox autoSpeakCheck = new CheckBox(this);
        autoSpeakCheck.setText("Speak lessons out loud while drawing");
        autoSpeakCheck.setChecked(settings.isAutoSpeakEnabled());
        autoSpeakCheck.setTextColor(palette.text);
        autoSpeakCheck.setTextSize(13.5f);
        body.addView(autoSpeakCheck);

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
        tempBar.setMax(15);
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

        // --- App Updates ---
        body.addView(sectionHeader("App Updates"));

        TextView versionInfo = new TextView(this);
        versionInfo.setText("Installed version: v" + AppUpdater.getCurrentVersionName(this)
                + " (build " + AppUpdater.getCurrentVersionCode(this) + ")");
        versionInfo.setTextSize(13);
        versionInfo.setTextColor(palette.textMuted);
        versionInfo.setPadding(0, 0, 0, dp(6));
        body.addView(versionInfo);
        CheckBox autoUpdate = new CheckBox(this);
        autoUpdate.setText("Check for updates on launch (once a day)");
        autoUpdate.setTextColor(palette.text);
        autoUpdate.setChecked(settings.checkOnStartup());
        autoUpdate.setOnCheckedChangeListener((button, enabled) -> settings.setCheckOnStartup(enabled));
        body.addView(autoUpdate);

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
                AppUpdater.UpdateResult res = AppUpdater.checkForUpdate(MainActivity.this, settings.getUpdateUrl());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    checkUpdateBtn.setEnabled(true);
                    if (res.error != null) {
                        updateStatus.setTextColor(palette.error);
                        updateStatus.setText("✗ " + res.error);
                    } else if (res.hasUpdate) {
                        updateStatus.setTextColor(palette.success);
                        String msg = "✓ Update available: v" + res.remoteName
                                + " (build " + res.remoteCode + ")";
                        if (!res.notes.isEmpty()) msg += "\n" + res.notes;
                        updateStatus.setText(msg);
                        installUpdateBtn.setVisibility(View.VISIBLE);
                        installUpdateBtn.setOnClickListener(iv -> {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                                    && !getPackageManager().canRequestPackageInstalls()) {
                                updateStatus.setText("Allow installs from AhaBoard, then tap Download & Install Update again.");
                                try {
                                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                            Uri.parse("package:" + getPackageName())));
                                } catch (android.content.ActivityNotFoundException ex) {
                                    updateStatus.setText("Allow installs from AhaBoard in Android Settings.");
                                }
                                return;
                            }
                            checkUpdateBtn.setEnabled(false);
                            installUpdateBtn.setEnabled(false);
                            installUpdateBtn.setText("Downloading…");
                            io.execute(() -> AppUpdater.downloadAndPrepareInstall(
                                    MainActivity.this,
                                    res,
                                    new AppUpdater.DownloadCallback() {
                                        @Override
                                        public void onProgress(int percent) {
                                            runOnUiThread(() -> installUpdateBtn.setText(
                                                    "Downloading… " + percent + "%"));
                                        }
                                        @Override
                                        public void onReady(Intent installIntent) {
                                            runOnUiThread(() -> {
                                                if (isFinishing() || isDestroyed()) return;
                                                checkUpdateBtn.setEnabled(true);
                                                installUpdateBtn.setEnabled(true);
                                                installUpdateBtn.setText("Download & Install Update");
                                                try {
                                                    startActivity(installIntent);
                                                } catch (Exception ex) {
                                                    updateStatus.setTextColor(palette.error);
                                                    updateStatus.setText("Could not launch installer: " + ex.getMessage());
                                                }
                                            });
                                        }
                                        @Override
                                        public void onError(String message) {
                                            runOnUiThread(() -> {
                                                if (isFinishing() || isDestroyed()) return;
                                                checkUpdateBtn.setEnabled(true);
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
        if (showUpdate) {
            showUpdate = false;
            scroll.post(() -> {
                scroll.scrollTo(0, versionInfo.getTop());
                checkUpdateBtn.performClick();
            });
        }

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
            settings.setWebResearchEnabled(researchCheck.isChecked());
            settings.setAutoSpeakEnabled(autoSpeakCheck.isChecked());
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
                "Handwritten Whiteboard + Voice",
                "AhaBoard plans internal Teacher's Notes first, then draws steps, diagrams, and computed math graphs on the board while speaking each step out loud."));
        body.addView(infoCard(
                "Grounded Web Research",
                "Before teaching, AhaBoard checks Wikipedia and DuckDuckGo so definitions, dates, and formulas are grounded in verified references."));
        body.addView(infoCard(
                "Cut In Anytime",
                "Tap 🎙️ Speak (or type a follow-up) mid-lesson to pause the tutor and ask why a step works."));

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

    // ------------------------------------------------------------- Dialogs & Helpers

    private void showTextDialog(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Close", null)
                .show();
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
                                attachedLabel = raw + " (" + text.length() + " chars)";
                                attachedContent = text;
                                Toast.makeText(this, "Attached URL (" + text.length() + " chars)", Toast.LENGTH_SHORT).show();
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
        if (!selected) bg.setStroke(dp(1), palette.border);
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
