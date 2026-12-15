package ai.ahaboard.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom Canvas-based whiteboard that renders handwritten-style steps,
 * mathematically computed graphs, and box-and-arrow diagrams with pen animation.
 */
public final class WhiteboardView extends View {

    public static final int TYPE_HEADER = 0;
    public static final int TYPE_WRITE = 1;
    public static final int TYPE_GRAPH = 2;
    public static final int TYPE_DIAGRAM = 3;
    public static final int TYPE_DIVIDER = 4;
    public static final int TYPE_TABLE = 5;

    private static final class BoardItem {
        final int type;
        final String text;
        int revealedChars;
        int measuredHeight;

        BoardItem(int type, String text) {
            this.type = type;
            this.text = text == null ? "" : text;
            this.revealedChars = (type == TYPE_WRITE) ? 0 : this.text.length();
        }
    }

    private final List<BoardItem> items = new ArrayList<>();
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint penGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint handPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private ThemePalette palette = ThemePalette.LIGHT;
    private float textSizeSp = 16.5f;
    private boolean animating = false;
    private int contentHeightPx = 0;

    public WhiteboardView(Context context) {
        super(context);
        Typeface cleanHand = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        if (cleanHand == null) {
            cleanHand = Typeface.SANS_SERIF;
        }
        handPaint.setTypeface(cleanHand);
        headerPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        labelPaint.setTypeface(Typeface.DEFAULT_BOLD);

        linePaint.setStyle(Paint.Style.STROKE);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setStrokeCap(Paint.Cap.ROUND);
        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeCap(Paint.Cap.ROUND);
        boxFillPaint.setStyle(Paint.Style.FILL);
        penGlowPaint.setStyle(Paint.Style.FILL);
    }

    public void applyTheme(ThemePalette p, float boardTextSp) {
        this.palette = p;
        this.textSizeSp = boardTextSp;

        dotPaint.setColor(p.border);
        dotPaint.setAlpha(110);

        linePaint.setColor(p.border);
        linePaint.setStrokeWidth(dp(1.2f));

        accentPaint.setColor(p.accent);
        accentPaint.setStrokeWidth(dp(3.5f));

        curvePaint.setColor(p.isDark ? 0xFF64B5F6 : 0xFF1E56A0);
        curvePaint.setStrokeWidth(dp(2.6f));

        boxFillPaint.setColor(p.surfaceAlt);
        penGlowPaint.setColor(p.accent);

        handPaint.setColor(p.text);
        handPaint.setTextSize(sp(this.textSizeSp));

        headerPaint.setColor(p.text);
        headerPaint.setTextSize(sp(this.textSizeSp + 3.0f));

        labelPaint.setColor(p.textMuted);
        labelPaint.setTextSize(sp(11.5f));

        requestLayout();
        invalidate();
    }

    public void clear() {
        items.clear();
        animating = false;
        requestLayout();
        invalidate();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public void addHeader(String title) {
        if (title == null || title.trim().isEmpty()) return;
        items.add(new BoardItem(TYPE_HEADER, title.trim()));
        requestLayout();
        invalidate();
    }

    public void addWrite(String line) {
        if (line == null) return;
        items.add(new BoardItem(TYPE_WRITE, line));
        startPenAnimation();
        requestLayout();
        invalidate();
    }

    public void addTable(String text) {
        if (text == null || text.isEmpty()) return;
        items.add(new BoardItem(TYPE_TABLE, text));
        requestLayout();
        invalidate();
    }

    public void addGraph(String spec) {
        if (spec != null && spec.length()>140) { addWrite(spec); return; }
        if (spec == null || spec.trim().isEmpty()) return;
        items.add(new BoardItem(TYPE_GRAPH, spec.trim()));
        requestLayout();
        invalidate();
    }

    public void addDiagram(String spec) {
        if (spec == null || spec.trim().isEmpty()) return;
        items.add(new BoardItem(TYPE_DIAGRAM, spec.trim()));
        requestLayout();
        invalidate();
    }

    public void addDivider() {
        items.add(new BoardItem(TYPE_DIVIDER, ""));
        requestLayout();
        invalidate();
    }

    public String exportPlainText() {
        StringBuilder sb = new StringBuilder();
        for (BoardItem item : items) {
            if (item.type == TYPE_DIVIDER) {
                sb.append("\n────────────────────────\n");
            } else if (item.type == TYPE_GRAPH) {
                sb.append("[Graph: ").append(item.text).append("]\n");
            } else if (item.type == TYPE_DIAGRAM) {
                sb.append("[Diagram: ").append(item.text).append("]\n");
            } else {
                sb.append(item.text).append("\n");
            }
        }
        return sb.toString().trim();
    }

    private void startPenAnimation() {
        if (animating) return;
        animating = true;
        postDelayed(penTick, 22);
    }

    private final Runnable penTick = new Runnable() {
        @Override
        public void run() {
            boolean pending = false;
            for (BoardItem item : items) {
                if (item.type == TYPE_WRITE && item.revealedChars < item.text.length()) {
                    item.revealedChars = Math.min(item.text.length(), item.revealedChars + 16);
                    pending = true;
                    break;
                }
            }
            invalidate();
            if (pending) {
                postDelayed(this, 22);
            } else {
                animating = false;
            }
        }
    };

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width <= 0) width = getResources().getDisplayMetrics().widthPixels;
        int innerWidth = Math.max(100, width - dp(32));

        int y = dp(16);
        for (BoardItem item : items) {
            int h = measureItemHeight(item, innerWidth);
            item.measuredHeight = h;
            y += h;
        }
        contentHeightPx = Math.max(dp(140), y + dp(20));
        setMeasuredDimension(width, contentHeightPx);
    }

    private int measureItemHeight(BoardItem item, int innerWidth) {
        switch (item.type) {
            case TYPE_HEADER: {
                StaticLayout layout = buildLayout(item.text, headerPaint, innerWidth);
                return layout.getHeight() + dp(14);
            }
            case TYPE_WRITE: {
                if (item.text.trim().isEmpty()) return dp(10);
                StaticLayout layout = buildLayout(item.text, handPaint, innerWidth);
                return layout.getHeight() + dp(8);
            }
            case TYPE_GRAPH:
                return dp(190);
            case TYPE_DIAGRAM:
                return flow(null, item.text, 0, 0, innerWidth);
            case TYPE_TABLE:
                return table(null, item.text, 0, 0, innerWidth);
            case TYPE_DIVIDER:
                return dp(22);
            default:
                return dp(12);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();

        // Subtle whiteboard dot-grid
        canvas.drawColor(palette.surface);
        android.graphics.Rect clip = canvas.getClipBounds();
        int step = dp(20);
        for (int gx = step; gx < w; gx += step) {
            for (int gy = Math.max(step, clip.top/step*step); gy < Math.min(clip.bottom+step,h); gy += step) {
                canvas.drawCircle(gx, gy, dp(1.0f), dotPaint);
            }
        }

        int padX = dp(16);
        int innerWidth = Math.max(100, w - padX * 2);
        int y = dp(16);

        for (BoardItem item : items) {
            if (y>clip.bottom) break;
            if (y+item.measuredHeight<clip.top) { y+=item.measuredHeight; continue; }
            switch (item.type) {
                case TYPE_HEADER: {
                    StaticLayout layout = buildLayout(item.text, headerPaint, innerWidth);
                    canvas.save();
                    canvas.translate(padX, y);
                    layout.draw(canvas);
                    canvas.restore();
                    float lineY = y + layout.getHeight() + dp(3);
                    float lineEnd = Math.min(padX + innerWidth, padX + headerPaint.measureText(item.text));
                    canvas.drawLine(padX, lineY, lineEnd, lineY, accentPaint);
                    y += item.measuredHeight;
                    break;
                }
                case TYPE_WRITE: {
                    if (!item.text.trim().isEmpty()) {
                        String visible = item.text.substring(0, Math.min(item.revealedChars, item.text.length()));
                        StaticLayout layout = buildLayout(visible, handPaint, innerWidth);
                        canvas.save();
                        canvas.translate(padX, y);
                        layout.draw(canvas);
                        canvas.restore();

                        // Active pen tip dot while drawing
                        if (item.revealedChars < item.text.length() && layout.getLineCount() > 0) {
                            int lastLine = layout.getLineCount() - 1;
                            float penX = padX + layout.getLineRight(lastLine) + dp(4);
                            float penY = y + (layout.getLineTop(lastLine) + layout.getLineBottom(lastLine)) * 0.5f;
                            canvas.drawCircle(penX, penY, dp(4.5f), penGlowPaint);
                        }
                    }
                    y += item.measuredHeight;
                    break;
                }
                case TYPE_GRAPH: {
                    drawGraph(canvas, item.text, padX, y, innerWidth, dp(176));
                    y += item.measuredHeight;
                    break;
                }
                case TYPE_DIAGRAM: {
                    flow(canvas, item.text, padX, y, innerWidth);
                    y += item.measuredHeight;
                    break;
                }
                case TYPE_TABLE: {
                    table(canvas, item.text, padX, y, innerWidth);
                    y += item.measuredHeight;
                    break;
                }
                case TYPE_DIVIDER: {
                    Paint divPaint = new Paint(linePaint);
                    divPaint.setPathEffect(new DashPathEffect(new float[]{dp(6), dp(5)}, 0));
                    canvas.drawLine(padX, y + dp(10), padX + innerWidth, y + dp(10), divPaint);
                    y += item.measuredHeight;
                    break;
                }
            }
        }
    }

    private void drawGraph(Canvas canvas, String spec, int left, int top, int width, int height) {
        String expr = spec;
        double xMin = -5.0, xMax = 5.0;
        int pipeIdx = spec.indexOf('|');
        if (pipeIdx > 0) {
            expr = spec.substring(0, pipeIdx).trim();
            String range = spec.substring(pipeIdx + 1).trim();
            String[] parts = range.split("\\.\\.");
            if (parts.length == 2) {
                try {
                    xMin = Double.parseDouble(parts[0].trim());
                    xMax = Double.parseDouble(parts[1].trim());
                    if (xMax <= xMin) {
                        xMin = -5.0;
                        xMax = 5.0;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String rhs = expr.replaceFirst("(?i)^y\\s*=\\s*", "").trim();

        RectF box = new RectF(left, top, left + width, top + height);
        canvas.drawRoundRect(box, dp(10), dp(10), boxFillPaint);
        canvas.drawRoundRect(box, dp(10), dp(10), linePaint);

        // Equation title
        canvas.drawText("y = " + rhs, left + dp(10), top + dp(16), labelPaint);

        float plotL = left + dp(24);
        float plotR = left + width - dp(14);
        float plotT = top + dp(24);
        float plotB = top + height - dp(16);
        float plotW = plotR - plotL;
        float plotH = plotB - plotT;

        // Sample points to find Y range
        int samples = 90;
        double[] xs = new double[samples + 1];
        double[] ys = new double[samples + 1];
        boolean[] valid = new boolean[samples + 1];
        double yMin = Double.POSITIVE_INFINITY;
        double yMax = Double.NEGATIVE_INFINITY;

        for (int i = 0; i <= samples; i++) {
            double x = xMin + (xMax - xMin) * i / samples;
            xs[i] = x;
            try {
                double val = MathEval.eval(rhs, x);
                if (!Double.isNaN(val) && !Double.isInfinite(val) && Math.abs(val) < 1e6) {
                    ys[i] = val;
                    valid[i] = true;
                    if (val < yMin) yMin = val;
                    if (val > yMax) yMax = val;
                }
            } catch (Exception ignored) {
            }
        }

        if (yMin == Double.POSITIVE_INFINITY || yMax == Double.NEGATIVE_INFINITY) {
            yMin = -5.0;
            yMax = 5.0;
        }
        if (Math.abs(yMax - yMin) < 1e-4) {
            yMin -= 1.0;
            yMax += 1.0;
        }
        double pad = (yMax - yMin) * 0.12;
        yMin -= pad;
        yMax += pad;

        // Axes
        float zeroX = (float) (plotL + ((0 - xMin) / (xMax - xMin)) * plotW);
        float zeroY = (float) (plotB - ((0 - yMin) / (yMax - yMin)) * plotH);
        if (zeroX >= plotL && zeroX <= plotR) {
            canvas.drawLine(zeroX, plotT, zeroX, plotB, linePaint);
        }
        if (zeroY >= plotT && zeroY <= plotB) {
            canvas.drawLine(plotL, zeroY, plotR, zeroY, linePaint);
        }

        // Smooth curve
        Path path = new Path();
        boolean started = false;
        for (int i = 0; i <= samples; i++) {
            if (!valid[i]) {
                started = false;
                continue;
            }
            float px = (float) (plotL + ((xs[i] - xMin) / (xMax - xMin)) * plotW);
            float py = (float) (plotB - ((ys[i] - yMin) / (yMax - yMin)) * plotH);
            if (!started) {
                path.moveTo(px, py);
                started = true;
            } else {
                path.lineTo(px, py);
            }
        }
        canvas.drawPath(path, curvePaint);
    }

    // The same layout pass measures and paints, including wrapped labels at large font scales.
    private int flow(Canvas canvas, String spec, int left, int top, int width) {
        String[] labels = spec.split("[-=]+>|→|⇒|\\|", 6);
        TextPaint text = new TextPaint(handPaint);
        text.setTextSize(sp(textSizeSp - 1));
        Paint line = new Paint(curvePaint);
        line.setStrokeWidth(dp(1.5f));
        int y = top + dp(6);
        int mid = left + width/2;
        for (int i=0; i<labels.length; i++) {
            String label = labels[i].trim().replaceAll("^\\[|\\]$", "");
            StaticLayout content = StaticLayout.Builder.obtain(label,0,label.length(),text,width-dp(24))
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
            int bottom = y + content.getHeight() + dp(16);
            if (canvas!=null) {
                RectF box = new RectF(left+dp(3),y,left+width-dp(3),bottom);
                canvas.drawRoundRect(box,dp(9),dp(9),boxFillPaint);
                canvas.drawRoundRect(box,dp(9),dp(9),line);
                canvas.save();
                canvas.translate(left+dp(12),y+dp(8));
                content.draw(canvas);
                canvas.restore();
                if (i+1<labels.length) {
                    int end=bottom+dp(16);
                    canvas.drawLine(mid,bottom,mid,end,line);
                    canvas.drawLine(mid-dp(5),end-dp(5),mid,end,line);
                    canvas.drawLine(mid+dp(5),end-dp(5),mid,end,line);
                }
            }
            y = bottom + dp(19);
        }
        return y-top;
    }

    private int table(Canvas canvas, String spec, int left, int top, int width) {
        String[] rows = spec.split(";+|\\n", 10);
        int y=top+dp(5);
        int cols=Math.min(3, rows[0].split("\\|").length);
        cols=Math.max(1,cols);
        int col=width/cols;
        TextPaint text = new TextPaint(handPaint);
        text.setTextSize(sp(textSizeSp-1));
        for (int i=0;i<rows.length;i++) {
            String[] values = rows[i].split("\\|",cols);
            StaticLayout[] cells=new StaticLayout[cols];
            text.setFakeBoldText(i==0);
            int height=0;
            for (int j=0;j<cols;j++) {
                cells[j]=buildLayout(j<values.length?values[j].trim():"",text,Math.max(1,col-dp(14)));
                height=Math.max(height,cells[j].getHeight()+dp(14));
            }
            if (canvas!=null) {
                if (i==0) canvas.drawRect(left,y,left+width,y+height,boxFillPaint);
                for (int j=0;j<cols;j++) {
                    int x=left+j*col;
                    canvas.drawRect(x,y,x+col,y+height,linePaint);
                    canvas.save();
                    canvas.translate(x+dp(7),y+dp(7));
                    cells[j].draw(canvas);
                    canvas.restore();
                }
            }
            y+=height;
        }
        return y-top+dp(14);
    }

    @SuppressWarnings("deprecation")
    private StaticLayout buildLayout(String text, TextPaint paint, int width) {
        return new StaticLayout(text, paint, width, Layout.Alignment.ALIGN_NORMAL, 1.15f, 0f, false);
    }

    private int dp(float v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    /**
     * Lightweight recursive-descent math expression evaluator for y = f(x).
     */
    private static final class MathEval {
        private final String s;
        private int pos = -1, ch;

        private MathEval(String s) {
            this.s = s;
        }

        static double eval(String expr, double x) {
            MathEval parser = new MathEval(expr);
            return parser.parse(x);
        }

        private void nextChar() {
            ch = (++pos < s.length()) ? s.charAt(pos) : -1;
        }

        private boolean eat(int charToEat) {
            while (ch == ' ') nextChar();
            if (ch == charToEat) {
                nextChar();
                return true;
            }
            return false;
        }

        private double parse(double xVal) {
            nextChar();
            double x = parseExpression(xVal);
            if (pos < s.length()) throw new RuntimeException("Unexpected: " + (char) ch);
            return x;
        }

        private double parseExpression(double xVal) {
            double x = parseTerm(xVal);
            for (;;) {
                if (eat('+')) x += parseTerm(xVal);
                else if (eat('-')) x -= parseTerm(xVal);
                else return x;
            }
        }

        private double parseTerm(double xVal) {
            double x = parseFactor(xVal);
            for (;;) {
                if (eat('*')) x *= parseFactor(xVal);
                else if (eat('/')) x /= parseFactor(xVal);
                else return x;
            }
        }

        private double parseFactor(double xVal) {
            if (eat('+')) return parseFactor(xVal);
            if (eat('-')) return -parseFactor(xVal);

            double x;
            int startPos = this.pos;
            if (eat('(')) {
                x = parseExpression(xVal);
                eat(')');
            } else if ((ch >= '0' && ch <= '9') || ch == '.') {
                while ((ch >= '0' && ch <= '9') || ch == '.') nextChar();
                x = Double.parseDouble(s.substring(startPos, this.pos));
            } else if (ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z') {
                while (ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z') nextChar();
                String name = s.substring(startPos, this.pos).toLowerCase();
                if ("x".equals(name)) {
                    x = xVal;
                } else if ("pi".equals(name)) {
                    x = Math.PI;
                } else if ("e".equals(name)) {
                    x = Math.E;
                } else {
                    double arg = parseFactor(xVal);
                    if ("sqrt".equals(name)) x = Math.sqrt(arg);
                    else if ("sin".equals(name)) x = Math.sin(arg);
                    else if ("cos".equals(name)) x = Math.cos(arg);
                    else if ("tan".equals(name)) x = Math.tan(arg);
                    else if ("abs".equals(name)) x = Math.abs(arg);
                    else if ("ln".equals(name)) x = Math.log(arg);
                    else if ("log".equals(name)) x = Math.log10(arg);
                    else throw new RuntimeException("Unknown: " + name);
                }
            } else {
                throw new RuntimeException("Unexpected: " + (char) ch);
            }

            if (eat('^')) x = Math.pow(x, parseFactor(xVal));
            return x;
        }
    }
}
