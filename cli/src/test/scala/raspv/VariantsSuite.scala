package raspv

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import raspv.crasp.{Evaluator, Parser}
import raspv.variants.*

/** Transformer Programs, RASP-L and S-RASP: the interpreter against languages and
  * recorded outputs, and the C-RASP translation against the interpreter. */
class VariantsSuite extends munit.FunSuite:
  // Relative to cli/, not Cli.Root, which CliSuite sets for its own tests in the same JVM.
  private val root = Path.of("..").toAbsolutePath.normalize
  private val dir = root.resolve("benchmarks/variants")
  private val small = root.resolve("cli/src/test/resources/variants/small.py")

  private def words(letters: List[String], n: Int) = VariantCli.words(letters).takeWhile(_.length <= n)

  private def translated(p: Program): Seq[String] => Boolean =
    val e = Evaluator(Parser.parse(ToCrasp.show(ToCrasp(p))))
    w => e.accepts(w)

  private def same(p: Program, n: Int, language: String => Boolean): Unit =
    val run = Interpreter(p)
    val crasp = translated(p)
    for w <- words(p.letters.sorted, n) do
      assertEquals(run.accepts(w), language(w.mkString), s"interpreter on ${w.mkString}")
      assertEquals(crasp(w), language(w.mkString), s"C-RASP on ${w.mkString}")

  private def label(w: String): Char =
    val closers = Map('b' -> 'a', 'd' -> 'c')
    def go(i: Int, stack: List[Char]): Char =
      if i == w.length then (if stack.isEmpty then 'T' else 'P')
      else if !closers.contains(w(i)) then go(i + 1, w(i) :: stack)
      else if stack.headOption.contains(closers(w(i))) then go(i + 1, stack.tail)
      else 'F'
    go(0, Nil)
  private def count(w: String, c: Char) = w.count(_ == c)

  private val languages = Map[String, String => Boolean](
    "rasp-l/dyck-1.py" -> (label(_) == 'T'),
    "rasp-l/dyck-1-bug.py" -> (w => count(w, 'a') == count(w, 'b')),
    "rasp-l/tomita-2.py" -> (_.matches("(ba)+")),
    "rasp-l/count-eq.py" -> (w => count(w, 'a') == count(w, 'b')),
    "rasp-l/anbn.py" -> (w => w.matches("a*b*") && count(w, 'a') == count(w, 'b')),
    "rasp-l/majority.py" -> (w => count(w, 'b') > count(w, 'a')),
    "s-rasp/anbn.srasp" -> (w => w.matches("a*b*") && count(w, 'a') == count(w, 'b')),
    "s-rasp/dyck-1.srasp" -> (label(_) == 'T'),
    "s-rasp/tomita-2.srasp" -> (_.matches("(ba)+")),
    "s-rasp/tomita-2-back.srasp" -> (_.matches("(ba)+")))

  test("the example programs accept their languages") {
    val files = List("rasp-l", "s-rasp").flatMap(d => Files.list(dir.resolve(d)).iterator.asScala.map(f => s"$d/${f.getFileName}"))
    assertEquals(files.toSet, languages.keySet)
    for (f, l) <- languages do
      val text = Files.readString(dir.resolve(f))
      same(if f.endsWith(".py") then RaspL.parse(text) else SRasp.parse(text), 9, l)
  }

  test("the Dyck references give the labels") {
    for c <- "TPF" do
      same(SRasp.parse(Files.readString(dir.resolve(s"references/dyck-1-$c.srasp"))), 9, label(_) == c)
      same(SRasp.parse(Files.readString(dir.resolve(s"references/dyck-2-$c.srasp")), Some(5)), 5, label(_) == c)
  }

  test("a Transformer Program gives the labels that Python computes") {
    val expected = Files.readAllLines(small.resolveSibling("small_labels.txt")).asScala.map(_.split(" ")).map(a => a(0) -> a(1)).toMap
    assertEquals(expected.size, 126)
    for c <- "TPF" do same(TransformerPrograms.read(small, c.toString), 6, w => expected(w) == c.toString)
    // Longer words are rejected: the program has no weights for their positions.
    assert(!translated(TransformerPrograms.read(small, "F"))(List.fill(7)("a")))
  }

  test("a changed helper function is rejected") {
    val text = Files.readString(small).replace("len(matches) if j == i", "0 if j == i")
    val csv = Files.readString(small.resolveSibling("small_weights.csv"))
    intercept[VariantError](TransformerPrograms.parse(text, csv, "T"))
  }

  test("B-RASP programs keep their semantics") {
    val folder = root.resolve("benchmarks/learning/reference/classic")
    for f <- Files.list(folder).iterator.asScala.filter(_.toString.endsWith(".brasp")) do
      val text = Files.readString(f)
      val b = raspv.brasp.Brasp.parse(text)
      same(SRasp.parse(text), if b.alphabet.length > 2 then 6 else 8, w => raspv.brasp.Brasp.accepts(b, w.map(_.toString)))
  }

  test("reductions, closest matches and positions agree with the interpreter") {
    val source = """alphabet = {"a": 0, "b": 1, "c": 2}
      |def accept(x):
      |    prev = shift_right(x, 2, default=1)
      |    m = kqv(x, prev, 3 * x + 1, leq, default=2, reduction="mean")
      |    low = kqv(prev, x, m, lambda k, q: k != q, default=5, reduction="min")
      |    n = where(x == 1, num_prev(x, prev), cumsum(m > 3))
      |    late = tok_map(indices(x) - 2 * n, lambda d: d > 1)
      |    return (seq_map(low, m, lambda a, b: (a + b) % 2 == 0) & late) | (indices(x) % 3 == 1)
      |""".stripMargin
    val p = RaspL.parse(source)
    same(p, 6, w => Interpreter(p).accepts(w.map(_.toString)))
    val induct = RaspL.parse(source.linesIterator.next() + "\ndef accept(x):\n    return induct(x, x, 1) == 1\n", maxLength = Some(6))
    same(induct, 6, w => { val j = (0 until w.length - 1).find(k => w(k) == w.last && k + 1 < w.length)
      j.fold(false)(k => w(k + 1) == 'b') })
  }

  test("unbounded symbols are refused, not approximated") {
    intercept[VariantError](ToCrasp(RaspL.parse("alphabet = {\"a\": 0}\ndef accept(x):\n    return firsts(x, x) == 0\n")))
  }

  /** Search against the plain interpreters on every word: the least counterexample and the counts, with the states
    * stored for all lengths, for some, and for none. */
  private def searchAgrees(name: String, a: VariantCli.Loaded, b: VariantCli.Loaded, n: Int): Unit =
    val letters = a.letters.toVector
    val all = words(a.letters, n).map(w => (w, a.accepts(w), b.accepts(w))).toList
    val relations = List[(Boolean, Boolean) => Boolean](_ != _, _ && !_, _ && _)
    for (violates, i) <- relations.zipWithIndex; stored <- List(1L << 24, 300L, 0L) do
      val bad = all.filter((_, x, y) => violates(x, y)).map(_._1)
      def run(count: Boolean) = Search.run(() => a.machine(letters, n), () => b.machine(letters, n), letters, n, violates,
        count, 60, stored, 2)
      val clue = s"$name, relation $i, $stored ints"
      for r <- List(run(false), run(true)) do
        assertEquals(r.counterexample, bad.headOption, clue)
        assert(r.shortest, clue)
      val counted = run(true)
      assertEquals(counted.complete, n, clue)
      assertEquals(counted.counts, Some((1 to n).toVector.map(l =>
        (bad.count(_.length == l).toLong, BigInt(letters.length).pow(l).toLong))), clue)

  private def loaded(f: Path, label: String = "T", maxLength: Option[Int] = None) =
    VariantCli.load(f.toString, VariantCli.Source(Some(label), "accept", "Out", maxLength, "auto"))

  test("the search agrees with running every word: example programs and C-RASP references") {
    val classic = root.resolve("benchmarks/learning/reference/classic")
    for (f, name) <- List("rasp-l/dyck-1.py" -> "dyck-1", "rasp-l/dyck-1-bug.py" -> "dyck-1", "rasp-l/anbn.py" -> "anbn",
        "s-rasp/anbn.srasp" -> "dyck-1", "rasp-l/tomita-2.py" -> "tomita-2", "s-rasp/tomita-2-back.srasp" -> "dyck-1") do
      searchAgrees(f, loaded(dir.resolve(f)), loaded(classic.resolve(s"$name.crasp")), 8)
    for name <- List("a-before-b", "a-star-b-star", "contains-ab") do
      searchAgrees(name, loaded(classic.resolve(s"$name.brasp")), loaded(classic.resolve("tomita-4.crasp")), 7)
    for c <- "TPF" do
      searchAgrees(s"dyck-2-$c", loaded(dir.resolve(s"references/dyck-2-$c.srasp"), maxLength = Some(5)),
        loaded(dir.resolve("references/dyck-2-T.srasp"), maxLength = Some(5)), 5)
  }

  test("the search agrees with running every word: a Transformer Program and its translation") {
    for c <- "TPF" do
      val p = loaded(small, c.toString)
      searchAgrees(s"small.py, $c", p, loaded(dir.resolve("references/dyck-1-T.srasp")), 6)
      val f = Files.createTempFile("raspv-variants-", ".crasp")
      try
        Files.writeString(f, ToCrasp.show(p.crasp()))
        searchAgrees(s"small.py and its translation, $c", p, loaded(f), 6)
      finally Files.delete(f)
  }

  test("the search agrees with running every word: reductions, closest matches, shifts and windows") {
    val source = """alphabet = {"a": 0, "b": 1, "c": 2}
      |def accept(x):
      |    prev = shift_right(x, 2, default=1)
      |    m = kqv(x, prev, 3 * x + 1, leq, default=2, reduction="mean")
      |    low = kqv(prev, x, m, lambda k, q: k != q, default=5, reduction="min")
      |    n = where(x == 1, num_prev(x, prev), cumsum(m > 3))
      |    late = tok_map(indices(x) - 2 * n, lambda d: d > 1)
      |    top = index_select(x, firsts(x, prev)) == lasts(prev, x) % 3
      |    return (seq_map(low, m, lambda a, b: (a + b) % 2 == 0) & late) | (indices(x) % 3 == 1) | top
      |""".stripMargin
    val f = Files.createTempFile("raspv-variants-", ".py")
    val g = Files.createTempFile("raspv-variants-", ".crasp")
    try
      Files.writeString(f, source)
      Files.writeString(g, """ALPHABET: a b c
        |A = a | b & 1 <= C2
        |Out = C1 <= C3 & !%3=1 | A & min(C1, C2) = C4
        |C1 = #a
        |C2 = #<(1,3) A
        |C3 = #<(2) (b | c) + #A
        |C4 = A ? C3 - C1 : max(C2, 1)
        |""".stripMargin)
      searchAgrees("reductions", loaded(f, maxLength = Some(7)), loaded(g), 7)
    finally { Files.delete(f); Files.delete(g) }
  }
