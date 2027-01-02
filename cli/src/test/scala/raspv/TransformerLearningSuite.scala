package raspv

import java.nio.file.{Files, Path}
import scala.util.Random
import raspv.crasp.{Evaluator, Parser}
import raspv.variants.*
import raspv.variants.Synthesis.{B, N}
import raspv.variants.Synthesis.B.*
import raspv.variants.Synthesis.N.*

/** Transformer Programs as a target of `rasp learn` and `rasp synthesize`. Only the last test calls a solver. */
class TransformerLearningSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")
  private val root = Path.of("..").toAbsolutePath.normalize
  private val Target = TransformerDialect
  private def temporary[A](body: Path => A): A =
    val dir = Files.createTempDirectory("raspv-transformer-")
    try body(dir)
    finally
      Files.list(dir).forEach(f => Files.delete(f))
      Files.delete(dir)
  private def load(f: Path, dialect: String = "auto") = VariantCli.load(f.toString, VariantCli.Source(None, "accept", "Out", None, dialect))
  private def words(letters: List[String], n: Int) = VariantCli.words(letters).takeWhile(_.length <= n).toVector
  private def long(r: Random, letters: List[String], n: Int) = Vector.fill(n) {
    val share = r.nextInt(6) / 6.0
    List.fill(7 + r.nextInt(30))(if r.nextDouble() < share then letters.head else letters(r.nextInt(letters.length))) }

  /** java.util.Random gives nearly the same first numbers for seeds that are close. */
  private def random(seed: Long) = Random(java.util.SplittableRandom(seed).nextLong())

  /** A random fact that a variable of the program can have. */
  private def inner(r: Random, k: Int, n: Int): B =
    def b = inner(r, k, n - 1)
    if n == 0 then (if r.nextInt(5) == 0 then Start else Tok(r.nextInt(k)))
    else r.nextInt(8) match
      case 0 => Not(b)
      case 1 => And(b, b)
      case 2 => Or(b, b)
      case 3 => Prev(b)
      case 4 => Ever(b)
      case 5 | 6 => Look(r.nextInt(3) > 0, b, b)
      case _ => Cmp(List(List(1, -1, 2, -3)(r.nextInt(4)) -> number(r, k, n - 1)), r.nextInt(9) - 4, r.nextBoolean())
  private def number(r: Random, k: Int, n: Int): N = r.nextInt(4) match
    case 0 => Pos
    case 1 => Own
    case _ => Count(inner(r, k, n))
  /** A random answer: a fact, a disjunction, or a conjunction with comparisons of counts. */
  private def answer(r: Random, k: Int, n: Int): B =
    def compared = Cmp(List.tabulate(2 + r.nextInt(2))(i => (if i % 2 == 0 then 1 else -1) * (1 + r.nextInt(2)) -> number(r, k, n - 1)),
      r.nextInt(5) - 2, r.nextInt(3) == 0)
    r.nextInt(4) match
      case 0 => inner(r, k, n + 1)
      case 1 => List.fill(2 + r.nextInt(2))(inner(r, k, n)).reduceLeft(Or(_, _))
      case 2 => compared
      case _ => (compared :: List.fill(1 + r.nextInt(2))(if r.nextInt(3) == 0 then compared else inner(r, k, n))).reduceLeft(And(_, _))

  test("a written program, read back and translated, means what the learner evaluates; random programs") {
    val (programs, seed) = (sys.env.getOrElse("RASPV_TRANSFORMER_PROGRAMS_RANDOM", "150").toInt, sys.env.getOrElse("RASPV_TRANSFORMER_SEED", "1").toInt)
    val dump = sys.env.get("RASPV_TRANSFORMER_DUMP").map(Path.of(_)) // for a comparison with Python
    var (varied, answers, compared) = (0, 0L, 0)
    temporary { dir =>
      for i <- 0 until programs do
        val r = random(seed * 100003L + i)
        val letters = List("a", "b", "c").take(2 + i % 2)
        val e = answer(r, letters.length, 1 + i % 3)
        val f = dump.getOrElse(dir).resolve(s"p$i.py")
        Target.write(f, letters, e)
        val p = load(f) // recognised as a Transformer Program
        assertEquals((p.letters, p.maxLength), (letters, None))
        assertEquals(p.direct().races, Nil, s"$e")
        val crasp = Evaluator(Parser.parse(ToCrasp.show(p.crasp())))
        val ws = words(letters, if letters.length == 2 then 7 else 5) ++ long(r, letters, 40)
        val values = Synthesis.Words(letters, ws)
        val ends = values.ends(values.value(e))
        val want = ws.indices.map(i => (ends(i >> 6) >>> i & 1) != 0)
        for (w, x) <- ws.zip(want) do
          assertEquals(p.accepts(w), x, s"program $i, $e on ${w.mkString}")
          assertEquals(crasp.accepts(w), x, s"C-RASP of program $i, $e on ${w.mkString}")
        answers += ws.length
        if want.distinct.length == 2 then varied += 1
        if Files.readString(f).contains("by_size(weights, \"") then compared += 1
        for d <- dump do Files.writeString(d.resolve(s"p$i.txt"), ws.zip(want).map((w, a) => s"${w.mkString} ${if a then "T" else "F"}\n").mkString)
    }
    println(s"$programs random programs, $answers words; $varied accept some of them and reject others; $compared compare counts with each other")
    assert(varied * 2 > programs && compared * 4 > programs && compared * 4 < 3 * programs)
  }

  test("the comparison of the written program with the learner notices planted errors") {
    temporary { dir =>
      val letters = List("a", "b")
      // a's and b's alike, no b before an a, and at most three a's before the last letter.
      val e = And(And(Cmp(List(1 -> Count(Tok(0)), -1 -> Count(Tok(1))), 0, true), Not(Ever(And(Tok(0), Prev(Tok(1)))))),
        Prev(Cmp(List(1 -> Count(Tok(0))), -3, false)))
      val f = dir.resolve("p.py")
      Target.write(f, letters, e)
      val (text, csv) = (Files.readString(f), Files.readString(dir.resolve("p_weights.csv")))
      val ws = words(letters, 8)
      val values = Synthesis.Words(letters, ws)
      val ends = values.ends(values.value(e))
      def right = { val p = load(f); ws.indices.forall(i => p.accepts(ws(i)) == ((ends(i >> 6) >>> i & 1) != 0)) }
      assert(right)
      def planted(what: String, text: String, csv: String) =
        Files.writeString(f, text)
        Files.writeString(dir.resolve("p_weights.csv"), csv)
        assert(!right, what)
      def changed(s: String, a: String, b: String) = { assert(s.contains(a), s"$a in\n$s"); s.replaceFirst(java.util.regex.Pattern.quote(a), b) }
      planted("a count of other letters", changed(text, "return key in {\"a\"}", "return key in {\"b\"}"), csv)
      planted("a constant of a count", changed(text, "x < 4", "x < 3"), csv)
      planted("the first match instead of the one before", changed(text, "return True", "return key == \"<s>\""), csv)
      planted("one inequality less", text, changed(csv, ",2,-2", ",0,-2"))
      for (l, i) <- csv.linesIterator.zipWithIndex if l.startsWith("table") && l.contains(",2,") do
        planted(s"no score for $l", text, csv.linesIterator.zipWithIndex.map((x, j) => if i == j then l.replaceFirst(",2,", ",0,") else x).mkString("", "\n", "\n"))
    }
  }

  private val lengths = 60
  test("on a^n every fact of a variable is constant from some n on, so that no program of the shape tells even lengths") {
    val ws = (1 to lengths).map(n => List.fill(n)("a"))
    val values = Synthesis.Words(List("a", "b"), ws)
    for i <- 0 until 2000 do
      val e = answer(random(i), 1, 1 + i % 3)
      val ends = values.ends(values.value(e))
      val last = (lengths - 20 until lengths).map(i => (ends(i >> 6) >>> i & 1) != 0)
      assertEquals(last.distinct.length, 1, s"$e")
  }

  private def classic(l: String) = root.resolve(s"benchmarks/learning/classic/$l/train.csv")
  private def reference(l: String) =
    val f = root.resolve(s"benchmarks/learning/reference/classic/$l.crasp")
    if Files.exists(f) then f else f.resolveSibling(s"$l.brasp")
  private def synthesize(dir: Path, l: String, alphabet: String, samples: Int, more: String*): (Int, String, List[String]) =
    val data = dir.resolve("data.csv")
    Files.writeString(data, Files.readString(classic(l)).linesIterator.take(samples).mkString("", "\n", "\n"))
    val out = java.io.ByteArrayOutputStream()
    val code = Console.withOut(out)(Cli.main(List("rasp", "synthesize", "--dialect", Target.name, "--data", data.toString, "--alphabet", alphabet,
      "--reference", reference(l).toString, "--out", dir.resolve("out.py").toString, "--log", dir.resolve("log").toString) ++ more))
    (code, out.toString, Files.readString(dir.resolve("log")).linesIterator.toList)
  /** A solver that gives no answer: every word of up to nine letters is compared, which is no proof. */
  private val NoSolver = List("--route", "kind2", "--kind2", "/usr/bin/true", "--max-length", "9", "--unknown-retries", "0")

  test("the loop learns from counterexamples and compares all words of up to nine letters; that is UNKNOWN, not PROVED") {
    temporary { dir =>
      for (l, alphabet) <- List("tomita-2" -> "a,b", "anbn" -> "a,b") do
        val (code, out, log) = synthesize(dir, l, alphabet, 30, NoSolver*)
        assertEquals(code, 3, s"$l: $out")
        assert(out.contains("words of up to 9 letters") && !out.contains("PROVED"), out)
        assert(log.length > 1 && log.init.forall(_.contains("\"counterexample\"")), s"$l: ${log.mkString("\n")}")
        val (p, r) = (load(dir.resolve("out.py")), load(reference(l)))
        for w <- words(List("a", "b"), 9) do assertEquals(p.accepts(w), r.accepts(w), s"$l on ${w.mkString}")
      // The file left behind is the bounded program with its own weights, also if later rounds learned others.
      val (code, _, log) = synthesize(dir, "tomita-2", "a,b", 300, "--route", "kind2", "--kind2", "/usr/bin/true", "--max-length", "9", "--unknown-retries", "2")
      assertEquals(code, 3)
      assertEquals(log.count(_.contains("no_difference_up_to")), 3, log.mkString("\n"))
      val (p, r) = (load(dir.resolve("out.py")), load(reference("tomita-2")))
      for w <- words(List("a", "b"), 9) do assertEquals(p.accepts(w), r.accepts(w), w.mkString)
    }
  }

  test("languages outside the shape are not reported as learned") {
    temporary { dir =>
      for l <- List("aa-star", "dyck-1") do
        val code = Console.withOut(java.io.ByteArrayOutputStream())(Cli.main(List("rasp", "learn", "--dialect", Target.name, "--data", classic(l).toString,
          "--alphabet", "a,b", "--out", dir.resolve("out.py").toString)))
        assertEquals(code, 2, l)
    }
  }

  test("an alphabet or a file name that our reader could not read back is refused") {
    temporary { dir =>
      def refused(letters: List[String], out: String) = intercept[VariantError](Target.write(dir.resolve(out), letters, Tok(0))).getMessage
      assert(refused(List("a", "c"), "p.py").contains("without a gap"))
      assert(refused(List("a", "b"), "p.rasp").contains(".py"))
      assert(refused(List("a", "b"), "p\".py").contains("quotes"))
    }
  }

  test("synthesize proves Classic languages for every length") {
    val kind2 = Path.of(sys.env.getOrElse("KIND2_BIN", root.resolve("kind2/bin/kind2").toString))
    assume(Files.isRegularFile(kind2), "Kind2 is not installed")
    temporary { dir =>
      for l <- List("contains-ab", "count-eq", "anbn") do
        val (code, out, _) = synthesize(dir, l, "a,b", 300, "--route", "kind2", "--kind2", kind2.toString)
        assertEquals(code, 0, s"$l: $out")
    }
  }
