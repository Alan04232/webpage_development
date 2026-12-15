import ai.ahaboard.app.*;
import java.util.*;
import java.io.*;

public class LessonTest implements TutorClient.StreamListener {
    List<String> out = new ArrayList<>();
    public void onMeta(String label) {}
    public void onNotes(String text) { out.add(text); }
    public void onSources(List<String> sources) {}
    public void onSpeak(String text) { out.add(text); }
    public void onDone(String text) {}
    public void onError(String text) { throw new AssertionError(text); }
    public void onBoardCommand(int kind, String text) { out.add(kind+"="+text); }

    static List<String> parse(String mixed, int size) {
        LessonTest t = new LessonTest();
        TutorClient.LineParser parser = new TutorClient.LineParser(t);
        for(int i=0; i<mixed.length(); i+=size)
            parser.feed(mixed.substring(i,Math.min(i+size,mixed.length())));
        parser.flush();
        return t.out;
    }

    public static void main(String[] args) throws Exception {
        String mixed = "<think>ignored</think>\n[NOTES]goals[/NOTES]HEADER: Waves\r\nSPEAK: Try it\nWRITE: speed\nGRAPH: y=x\nDIAGRAM: A -> B\nTABLE: x | y ; 1 | 1";
        for(int n=1; n<=mixed.length(); n++) {
            List<String> out = parse(mixed,n);
            assert out.equals(Arrays.asList("goals","0=Waves","Try it","1=speed","2=y=x","3=A -> B","5=x | y ; 1 | 1")) : out;
        }
        List<String> recovery = parse("# Push\nAdd to the top.\n# Pop\nRemove from the top.",4);
        assert recovery.contains("3=Push -> Pop") : recovery;
        assert recovery.get(recovery.size()-1).startsWith("5=Review");
        assert parse("| term | meaning |\n|---|---|\n| A | area |",2).get(0).startsWith("5= term");
        String pdf="BT (The plant makes sugar by using energy from sunlight and water.) Tj ET";
        assert PdfExtractor.extractText(new ByteArrayInputStream(pdf.getBytes()),6000).contains("sunlight");
        assert PdfExtractor.extractText(new ByteArrayInputStream(new byte[1024]),6000).isEmpty();
        java.lang.reflect.Method eval=Class.forName("ai.ahaboard.app.WhiteboardView$MathEval").getDeclaredMethod("eval",String.class,double.class);
        eval.setAccessible(true);
        assert (double) eval.invoke(null,"x^2-4",3d)==5d;
        assert (double) eval.invoke(null,"sin(pi/2)",1d)==1d;
        System.out.println("Stream, Markdown, diagram, table, PDF and graph checks passed.");
    }
}
