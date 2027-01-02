package raspv

import java.nio.file.{Files, Path}
import scala.util.Random
import raspv.crasp.{Evaluator, Parser}
import raspv.variants.*

/** Transformer Programs without positions that use a count in a lookup table or in a predicate: the translation for
  * words of every length against the program's own evaluator. Nothing here calls a solver, except the last test. */
class CountTableSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")
  private val root = Path.of("..").toAbsolutePath.normalize
  private def file(name: String) = root.resolve(s"cli/src/test/resources/variants/unbounded/$name")

  private def translated(p: Program): Seq[String] => Boolean =
    val e = Evaluator(Parser.parse(ToCrasp.show(ToCrasp(p))))
    w => e.accepts(w)
  private val short = VariantCli.words(List("a", "b")).takeWhile(_.length <= 7).map(_.toVector).toVector
  /** Words of 8 to 60 letters, many with one letter far more often than the other. */
  private def long(r: Random, n: Int) = Vector.fill(n) {
    val share = r.nextInt(5) / 4.0
    Vector.fill(8 + r.nextInt(53))(if r.nextDouble() < share then "a" else "b") }
  private def difference(f: Seq[String] => Boolean, g: Seq[String] => Boolean, words: Seq[Vector[String]]) =
    words.find(w => f(w) != g(w)).map(_.mkString)

  // -- programs written as text -----------------------------------------------------------

  /** body: functions and vectors; numeric and categorical: the vectors that have scores. */
  private def source(body: String, categorical: List[String], numeric: List[String]): String =
    val tables = categorical.map("by_value" -> _) ++ numeric.map("by_size" -> _)
    s"""${Helpers.causal}
       |
       |def run(tokens):
       |    w = read_weights("x_weights.csv")
       |    ones = [1] * len(tokens)
       |${body.stripTrailing.linesIterator.map("    " + _).mkString("\n")}
       |    return choose_labels(w, ${tables.map((f, n) => s"$f(w, \"$n\", $n)").mkString(", ")})
       |""".stripMargin

  private val counts = """def pa(q, k):
    |    return k == "a"
    |sa = select(tokens, tokens, pa)
    |na = aggregate_sum(sa, ones)
    |def pb(q, k):
    |    return k == "b"
    |sb = select(tokens, tokens, pb)
    |nb = aggregate_sum(sb, ones)
    |""".stripMargin
  private val symbols = "feature,value,F,T\ntokens,a,0,0\ntokens,b,0,0\ntokens,<s>,0,0\n" // the alphabet
  private val bit = s"${symbols}t,0,0,0\nt,1,0,1\nt,2,0,2\n" // accept where t is not 0

  /** A program that accepts where the function f of these vectors is not 0. */
  private def accepting(f: String, vectors: List[String]): Program =
    val ks = vectors.indices.map(i => s"k$i").mkString(", ")
    val from = if vectors.length == 1 then vectors.head else s"zip(${vectors.mkString(", ")})"
    TransformerPrograms.parse(source(s"$counts${f.stripTrailing}\nt = [f($ks) for $ks in $from]\n", List("t"), Nil), bit, "T")

  /** Random programs: counts, tables over them in several forms, and selectors that read counts, tables or positions. */
  private final class Generator(r: Random):
    private val body = StringBuilder(counts)
    private val kinds = scala.collection.mutable.LinkedHashMap("tokens" -> 't', "na" -> 'n', "nb" -> 'n', "positions" -> 'n')
    private var n = 0
    private def name(s: String) = { n += 1; s"$s$n" }
    private def pick[A](xs: Seq[A]): A = xs(r.nextInt(xs.length))
    private def constant(kind: Char): String = kind match
      case 't' => pick(List("\"a\"", "\"b\"", "\"<s>\""))
      case 'c' => r.nextInt(4).toString
      case _   => pick(List(0, 1, 1, 2, 2, 3, 4, 5, 7, 12, 20)).toString

    /** A condition on x, which has this kind. */
    private def condition(x: String, kind: Char): String =
      if kind == 'n' && r.nextInt(3) == 0 then
        pick(List(s"$x < ${constant(kind)}", s"$x >= ${constant(kind)}", s"${constant(kind)} < $x <= ${constant(kind)}",
          s"not $x", s"$x != ${constant(kind)}"))
      else s"$x ${if r.nextInt(5) == 0 then "not in" else "in"} {${List.fill(1 + r.nextInt(3))(constant(kind)).mkString(", ")}}"

    private def table(): Unit =
      val vs = List.fill(1 + r.nextInt(2))(pick(kinds.keys.toSeq)) ++ (if r.nextInt(6) == 0 then List(pick(kinds.keys.toSeq)) else Nil)
      val (f, out) = (name("f"), name("c"))
      val ps = vs.indices.map(i => s"x$i")
      val ks = vs.map(kinds)
      def rows(k: Int) = List.fill(k)(ks.map(constant)).map(c => if c.length == 1 then c.head else c.mkString("(", ", ", ")")).mkString("{", ", ", "}")
      body ++= s"def $f(${ps.mkString(", ")}):\n    key = ${if ps.length == 1 then ps.head else ps.mkString("(", ", ", ")")}\n"
      for i <- 0 to r.nextInt(3) do
        val c = if r.nextInt(3) < 2 then s"key in ${rows(1 + r.nextInt(8))}" else ps.zip(ks).map(condition(_, _)).mkString(pick(List(" and ", " or ")))
        body ++= s"    ${if i == 0 then "if" else "elif"} $c:\n        return ${r.nextInt(4)}\n"
      body ++= s"    return ${r.nextInt(4)}\n"
      val cs = vs.indices.map(i => s"k$i").mkString(", ")
      body ++= s"$out = [$f($cs) for $cs in ${if vs.length == 1 then vs.head else vs.mkString("zip(", ", ", ")")}]\n"
      kinds(out) = 'c'

    /** A count whose selector may read counts, and may have no case for some queries. */
    private def sum(): Unit =
      val (q, k) = (pick(kinds.keys.toSeq), pick(kinds.keys.toSeq))
      val (p, s, out) = (name("p"), name("s"), name("n"))
      body ++= s"def $p(q, k):\n"
      for i <- 0 to r.nextInt(3) do
        body ++= s"    ${if i == 0 then "if" else "elif"} ${condition("q", kinds(q))}:\n        return ${condition("k", kinds(k))}\n"
      val values = pick("ones" +: kinds.collect { case (v, 'c') => v }.toSeq)
      body ++= s"$s = select($k, $q, $p)\n$out = aggregate_sum($s, $values)\n"
      if values == "ones" then kinds(out) = 'n' // the others are only scored

    /** A letter attends to the nearest earlier position with something that it does not have itself. */
    private def closest(): Unit =
      val (p, s, out) = (name("p"), name("s"), name("t"))
      val v = pick(kinds.collect { case (v, 't' | 'c') => v }.toSeq)
      body ++= s"def $p(q, k):\n    if q == \"a\":\n        return k == \"b\"\n    return k == \"a\"\n" +
        s"$s = select_closest(tokens, tokens, $p)\n$out = aggregate($s, $v)\n"
      kinds(out) = kinds(v)

    /** The text and the weights. */
    def program(): (String, String) =
      body.insert(0, "positions = range(len(tokens))\n")
      table()
      for _ <- 0 until 2 + r.nextInt(4) do List(() => table(), () => table(), () => sum(), () => closest())(r.nextInt(4))()
      table()
      val finite = kinds.toList.filter((v, k) => k != 'n')
      val numeric = kinds.toList.collect { case (v, 'n') if v != "positions" => v }
      val last = finite.last._1
      val csv = StringBuilder("feature,value,F,T\n")
      for (v, k) <- finite; x <- if k == 't' then List("a", "b", "<s>") else List("0", "1", "2", "3") do
        // The last table decides most.
        csv ++= s"$v,$x,${r.nextInt(if v == last then 40 else 9)},${r.nextInt(if v == last then 40 else 9)}\n"
      for v <- numeric do csv ++= s"$v,_,${if r.nextInt(4) == 0 then r.nextInt(3) else 0},0\n"
      (source(body.toString, finite.map(_._1), numeric), csv.toString)

  test("random programs: the translation for every length agrees with the evaluator on all short and on random long words") {
    val (programs, seed) = (sys.env.getOrElse("RASPV_COUNT_PROGRAMS", "150").toInt, sys.env.getOrElse("RASPV_COUNT_SEED", "1").toInt)
    // To run the same programs with Python: the text, the weights, and the evaluator's answers.
    val dump = sys.env.get("RASPV_COUNT_DUMP").map(Path.of(_))
    var (varied, sums) = (0, 0)
    for i <- 0 until programs do
      val r = Random(java.util.SplittableRandom(seed * 100003L + i).nextLong())
      val (text, csv) = Generator(r).program()
      val p = TransformerPrograms.parse(text, csv, "T")
      assertEquals(p.maxLength, None)
      val run = Interpreter(p)
      val crasp = try translated(p) catch case e: VariantError => fail(s"program $i: ${e.getMessage}\n$text")
      val words = short ++ long(r, 60)
      val answers = words.map(run.accepts)
      if answers.distinct.length == 2 then varied += 1
      if text.contains("select(n") then sums += 1
      for (w, a) <- words.zip(answers) do assertEquals(crasp(w), a, s"program $i on ${w.mkString}\n$text")
      for d <- dump do
        Files.writeString(d.resolve(s"p$i.py"), text)
        Files.writeString(d.resolve(s"p${i}_weights.csv"), csv)
        Files.writeString(d.resolve(s"p$i.txt"), words.zip(answers).map((w, a) => s"${w.mkString} ${if a then "T" else "F"}\n").mkString)
    println(s"$programs random programs; $varied accept some of the words and reject others; $sums select by a count")
    assert(varied * 3 > programs)
  }

  // -- the languages of the written programs ------------------------------------------------

  private def count(w: String, c: Char) = w.count(_ == c)
  private val languages = Map[String, String => Boolean](
    "count-in-table" -> (count(_, 'a') <= 3),
    "two-counts-in-table" -> (w => count(w, 'a') == count(w, 'b') && count(w, 'a') <= 3),
    "count-and-letter-in-table" -> (w => if w.last == 'b' then Set(2, 4)(count(w, 'a')) else count(w, 'a') == 1),
    "count-as-query" -> (w => w.contains('a') && count(w, 'b') <= 1),
    "count-as-key" -> (_.matches("b*ab*ab(a|b)*")))
  /** The words on which the wrong versions first differ; all have more than 12 letters. */
  private val wrong = Map("count-in-table" -> "a" * 15, "two-counts-in-table" -> ("a" * 7 + "b" * 8),
    "count-and-letter-in-table" -> ("a" * 13 + "b"), "count-as-query" -> ("b" * 14 + "a"), "count-as-key" -> ("a" * 14))

  test("the programs, their translations and the references accept their languages, and each wrong version differs on a long word") {
    val r = Random(7)
    for (name, language) <- languages do
      val p = TransformerPrograms.read(file(s"$name.py"), "T")
      val q = TransformerPrograms.read(file(s"$name.wrong.py"), "T")
      val reference = Evaluator(Parser.parse(Files.readString(file(s"$name.crasp"))))
      val words = VariantCli.words(List("a", "b")).takeWhile(_.length <= 10).map(_.toVector).toVector ++ long(r, 200)
      for f <- List(Interpreter(p).accepts(_), translated(p), (w: Seq[String]) => reference.accepts(w)) do
        assertEquals(difference(f, w => language(w.mkString), words), None, name)
      val bad = wrong(name).map(_.toString)
      for f <- List(Interpreter(q).accepts(_), translated(q)) do
        assertEquals(f(bad), !language(wrong(name)), name)
        assertEquals(difference(f, w => language(w.mkString), VariantCli.words(List("a", "b")).takeWhile(_.length <= 10).map(_.toVector).toVector), None, name)
  }

  test("the comparison notices planted errors") {
    val r = Random(11)
    val words = short ++ long(r, 200) ++ (0 to 40).map(n => Vector.fill(n)("b") ++ Vector.fill(n)("a")) ++ (1 to 40).map(Vector.fill(_)("a"))
    def noticed(good: Program, bad: Program) = difference(Interpreter(good).accepts, translated(bad), words).isDefined
    def f(rows: String, default: Int = 0) = s"def f(key):\n    if key in {$rows}:\n        return 1\n    return $default\n"
    val good = accepting(f("2, 3, 9"), List("na"))
    assert(!noticed(good, good))
    // Another table: one entry changed, one more, one less, another default (only above the listed values, or everywhere).
    for bad <- List(f("2, 3, 10"), f("2, 3, 9, 25"), f("2, 3"), f("2, 3, 9", 1),
        "def f(key):\n    if key in {2, 3, 9} or key > 9:\n        return 1\n    return 0\n") do
      assert(noticed(good, accepting(bad, List("na"))), bad)
    val pair = "def f(x, y):\n    key = (x, y)\n    if key in {(2, 3), (4, 4), (11, 0)}:\n        return 1\n    return 0\n"
    for (x, y) <- List("(4, 4)" -> "(4, 5)", "(11, 0)" -> "(11, 1)", "(2, 3)" -> "(3, 2)") do
      assert(noticed(accepting(pair, List("na", "nb")), accepting(pair.replace(x, y), List("na", "nb"))), y)
    // An error in the translation itself: the function hides one of its constants, as if it did not change there.
    def hiding(v: Vec.MapV, hidden: Set[Long]): Vec.MapV =
      final class Lying extends (List[Value] => Value), Cutting:
        def apply(xs: List[Value]) = v.f(xs)
        def cuts(known: List[Option[List[Value]]]) = v.f.asInstanceOf[Cutting].cuts(known).map(_ -- hidden)
      Vec.MapV(v.args, Lying())
    val nb = Vec.Sum(Vec.Token(), Vec.Token(), Vec.const(1L), (_, k) => k == "b")
    final class Member(xs: Set[Long]) extends (List[Value] => Value), Cutting:
      def apply(v: List[Value]) = if xs(Values.num(v.head)) then 1L else 0L
      def cuts(known: List[Option[List[Value]]]) = List(xs)
    def whole(accept: Vec) = Program(List("a" -> "a", "b" -> "b"), Some("<s>"), None, accept)
    val m = Vec.MapV(List(nb), Member(Set(2L, 3L, 9L)))
    assert(!noticed(whole(m), whole(hiding(m, Set(50L)))))
    for c <- List(2L, 9L) do assert(noticed(whole(m), whole(hiding(m, Set(c)))), s"hidden constant $c")
  }

  test("a function does not change between its cuts") {
    val r = Random(3)
    for i <- 0 until 300 do
      def c() = r.nextInt(12) - 2
      val conditions = List.fill(3)(List(s"n in {${c()}, ${c()}}", s"(t, n) in {(\"a\", ${c()}), (\"b\", ${c()})}", s"n > ${c()}", s"${c()} <= n < ${c()}",
        "n", "not n", s"n != ${c()} and t == \"a\"", s"(n, n) == (${c()}, ${c()})", s"n not in {${c()}}", s"n in {${c()}: 1}")(r.nextInt(10)))
      val text = s"def f(t, n):\n    if ${conditions(0)}:\n        return ${if r.nextBoolean() then s"1 if ${conditions(1)} else 2" else "3"}\n" +
        s"    elif ${conditions(2)}:\n        return 4\n    return 5\n"
      val py = PythonEvaluator(scala.collection.mutable.HashMap.empty)
      val f = MiniPython.parse(text) match
        case List(d: MiniPython.Stmt.Def) => py.define(d)
        case _                            => fail(text)
      val parts = Cuts.parts(py.cuts(f, List(Some(List("a", "b")), None))(1))
      for n <- -30L to 30L do
        assertEquals(parts.count(Cuts.contains(_, n)), 1, text)
        for t <- List("a", "b") do
          assertEquals(py.call(f, List(t, n)), py.call(f, List(t, Cuts.sample(parts.find(Cuts.contains(_, n)).get))), s"$t, $n\n$text")
  }

  // -- what is refused -------------------------------------------------------------------------

  private def refused(p: => Program, reason: String): Unit =
    val m = intercept[VariantError](ToCrasp(p)).getMessage
    assert(m.contains(reason), m)

  test("a table without a default is refused if a value is not listed, and read if its cases cover all") {
    val partial = accepting("def f(key):\n    if key in {0, 1, 2}:\n        return 1\n    elif key in {3, 4, 5}:\n        return 0\n", List("na"))
    refused(partial, "the function f has no value for 6 and no default")
    // The program itself stops there too.
    assertEquals(Interpreter(partial).accepts(List.fill(5)("a")), false)
    assert(intercept[VariantError](Interpreter(partial).accepts(List.fill(6)("a"))).getMessage.contains("no value for 6"))
    refused(accepting("def f(t, n):\n    key = (t, n)\n    if key in {(\"a\", 0), (\"a\", 1), (\"b\", 0)}:\n        return 1\n", List("tokens", "na")), "no default")
    val covered = accepting("def f(key):\n    if key <= 2:\n        return 1\n    elif key > 2:\n        return 0\n", List("na"))
    assertEquals(difference(Interpreter(covered).accepts, translated(covered), short ++ long(Random(5), 50)), None)
    // BOS is no letter, and has no case here; its score would be looked up too.
    val e = intercept[VariantError](accepting("def f(t, n):\n    if t == \"a\":\n        return 1\n    elif t == \"b\":\n        return 0\n", List("tokens", "na")))
    assert(e.getMessage.contains("no value for <s>, 0"), e.getMessage)
  }

  test("other uses of a count are refused, not approximated") {
    for (f, args, reason) <- List(
        ("def f(x, y):\n    return 1 if x < y else 0\n", List("na", "nb"), "compares it with something that is no constant"),
        ("def f(x, y):\n    return 1 if x == y else 0\n", List("na", "nb"), "compared with each other"),
        ("def f(x, y):\n    return 1 if (x, 1) == (y, 1) else 0\n", List("na", "nb"), "compared with each other"),
        ("def f(x):\n    return 1 if x % 2 == 0 else 0\n", List("na"), "operand of '%'"),
        ("def f(x):\n    return 1 if x + 1 in {3} else 0\n", List("na"), "operand of '+'"),
        ("def f(x):\n    return 1 if 3 in {x} else 2 * x\n", List("na"), "operand of '*'"),
        ("def f(x):\n    return {0: 1, 1: 1}[x]\n", List("na"), "index"),
        ("def f(x):\n    return 1 if x < 9223372036854775807 else 0\n", List("na"), "beyond 2^53"),
        ("def f(x):\n    if x in {1, 2}:\n        return 1\n    return x\n", List("na"), "returns it")) do
      refused(accepting(f, args), reason)
    // The number itself is a constant where it equals one.
    val p = accepting("def f(x):\n    if x in {1, 2}:\n        return x\n    return 0\n", List("na"))
    assertEquals(difference(Interpreter(p).accepts, translated(p), short ++ long(Random(5), 50)), None)
    // A count as the value that attention copies, as a category of the scores, and a sum of counts.
    val copied = s"${counts}def p(q, k):\n    return k == \"a\" if q == \"b\" else k == \"b\"\ns = select_closest(tokens, tokens, p)\n"
    def parsed(body: String, c: List[String], n: List[String], csv: String) = TransformerPrograms.parse(source(body, c, n), symbols + csv, "T")
    refused(parsed(s"${copied}t = aggregate(s, na)\ndef f(x):\n    return 1 if x == 1 else 0\nu = [f(x) for x in t]\n", List("u"), Nil, "u,0,0,0\nu,1,0,1\n"), "an unbounded number")
    refused(parsed(counts, List("na"), Nil, "na,0,0,0\nna,1,0,1\n"), "an unbounded number")
    refused(parsed(s"${counts}s2 = select(tokens, tokens, pa)\nn2 = aggregate_sum(s2, nb)\n", Nil, List("n2"), "n2,_,0,1\n"), "a sum over an unbounded number")
    // A result without a score: the published code would stop.
    refused(parsed(s"${counts}def f(x):\n    return 7 if x == 20 else 0\nt = [f(x) for x in na]\n", List("t"), Nil, "t,0,0,1\n"), "no weight for the value 7 of t")
  }

  private def loaded(name: String, maxLength: Option[Int] = None) =
    VariantCli.load(file(name).toString, VariantCli.Source(Some("T"), "accept", "Out", maxLength, "auto"))
  private def verdict(a: VariantCli.Loaded, b: VariantCli.Loaded, kind2: String, maxWords: Int = 5000): (String, Int) =
    val out = java.io.ByteArrayOutputStream()
    val code = Console.withOut(out)(VariantCli.verify(a, b, "equivalent", Some("kind2"), 120, maxWords, Some(kind2), None, None))
    (out.toString.linesIterator.toList.lastOption.getOrElse(""), code)

  test("verify says UNSUPPORTED for a table that does not cover all values, also when a short word meets the gap") {
    val dir = Files.createTempDirectory("raspv-count-")
    try
      for gap <- List(3, 30) do
        val text = Files.readString(file("count-in-table.py")).replace("key in {0, 1, 2, 3}", s"key in {${(0 until gap).mkString(", ")}}")
          .replace("            return 1\n        return 0\n", "            return 1\n")
        Files.writeString(dir.resolve("p.py"), text)
        Files.copy(file("count-in-table_weights.csv"), dir.resolve("p_weights.csv"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        val p = VariantCli.load(dir.resolve("p.py").toString, VariantCli.Source(Some("T"), "accept", "Out", None, "auto"))
        Files.writeString(dir.resolve("all.crasp"), "ALPHABET: a b\n\nOut = a | b\n")
        val all = VariantCli.load(dir.resolve("all.crasp").toString, VariantCli.Source(None, "accept", "Out", None, "auto"))
        val (last, code) = verdict(p, all, "/no/kind2")
        assertEquals(code, 1, last)
        assert(last.startsWith("UNSUPPORTED") && last.contains(s"no value for $gap and no default"), last)
    finally { Files.list(dir).forEach(Files.delete(_)); Files.delete(dir) }
  }

  test("counts in tables are proved for every length, and wrong tables refuted") {
    val kind2 = Path.of(sys.env.getOrElse("KIND2_BIN", root.resolve("kind2/bin/kind2").toString))
    assume(Files.isRegularFile(kind2), "Kind2 is not installed")
    // The verdict of a solver goes to the standard output of the process, so only the exit code is compared.
    for name <- languages.keys do
      assertEquals(verdict(loaded(s"$name.py"), loaded(s"$name.crasp"), kind2.toString)._2, 0, name)
      assertEquals(verdict(loaded(s"$name.wrong.py"), loaded(s"$name.crasp"), kind2.toString)._2, 2, name)
  }
