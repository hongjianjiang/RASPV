import java.nio.file.*; import java.util.*;
import scala.jdk.javaapi.CollectionConverters;

/** Lines "program.json words.csv" on stdin; prints both, the number of words and the number of wrong labels. */
public class HeldOut { public static void main(String[] a) throws Exception {
  for (String l : new String(System.in.readAllBytes()).split("\n")) {
    String[] f = l.split(" "); int n = 0, wrong = 0;
    var p = raspv.drasp.Codec$.MODULE$.read(Files.readString(Path.of(f[0])));
    for (String row : Files.readAllLines(Path.of(f[1]))) {
      if (row.isBlank() || row.strip().length() < 3) continue; // no empty word
      var w = new ArrayList<String>(); for (char c : row.strip().substring(2).toCharArray()) w.add("" + c);
      var word = CollectionConverters.asScala(w).toVector();
      if (raspv.drasp.Interpreter$.MODULE$.accepts(p, word, scala.Option.empty()) != row.startsWith("+")) wrong++;
      n++; }
    System.out.println(f[0] + " " + f[1] + " " + n + " " + wrong); } } }
