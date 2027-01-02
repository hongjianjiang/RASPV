package raspv

import java.nio.file.{Files, Path}
import scala.util.Random
import raspv.crasp.{Comparison, Evaluator, Parser, Properties}
import raspv.lustre.{BinaryOperator as Op, Program as _, *}
import raspv.variants.*

/** select_closest where a letter can be its own closest match, for words of every length: the translation (C-RASP where
  * there is one, else Lustre, run by LustreRun) against the program's own evaluator. Only the last two tests call a solver. */
class ClosestSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")
  private val root = Path.of("..").toAbsolutePath.normalize
  private def file(name: String) = root.resolve(s"cli/src/test/resources/variants/unbounded/$name")
  private val letters = List("a", "b", "c")
  private def words(n: Int, ls: List[String] = letters) = VariantCli.words(ls).dropWhile(_.length < n).takeWhile(_.length == n).map(_.toVector).toVector
  /** Words of 8 to 60 letters, many with one letter far more often than the others and long stretches of it. */
  private def long(r: Random, n: Int) = Vector.fill(n) {
    val common = letters(r.nextInt(3))
    val share = r.nextInt(8) / 8.0
    val w = Vector.fill(8 + r.nextInt(53))(if r.nextDouble() < share then common else letters(r.nextInt(3)))
    if r.nextBoolean() then w else w.take(r.nextInt(8)) ++ Vector.fill(r.nextInt(20))(common) ++ w.takeRight(1 + r.nextInt(12)) }

  /** Is every prefix of the word accepted? The programs are causal, so that one run decides all prefixes. */
  private type Answers = Vector[String] => Vector[Boolean]
  private def evaluator(p: Program): Answers = w =>
    val r = Interpreter(p).run(w)
    (1 to w.length).map(i => r.at(p.accept, i) != 0L).toVector
  private def crasp(d: Direct): Answers =
    val e = Evaluator(Parser.parse(ToCrasp.show(d.crasp)))
    w => { val s = e.semantics(w); w.indices.map(s.ruleB("Out", _)).toVector }
  private def lustre(d: Direct, change: raspv.lustre.Program => raspv.lustre.Program = identity): Answers = lustreOf(d, "Out", change)
  private def lustreOf(d: Direct, out: String, change: raspv.lustre.Program => raspv.lustre.Program = identity): Answers =
    val m = raspv.crasp.ToLustre.alphabetMap(d.crasp.alphabet)
    val p = change(d.define(raspv.crasp.ToLustre.translate(d.crasp, "MAIN", "__I__", out), "MAIN"))
    w => { val r = LustreRun(p, "MAIN", w.map(x => m(x).toLong)); w.indices.map(r.value(out, _) == true).toVector }
  private def translated(d: Direct): Answers = if d.races.isEmpty then crasp(d) else lustre(d)

  private def source(body: String, categorical: List[String], numeric: List[String]): String =
    val tables = categorical.map("by_value" -> _) ++ numeric.map("by_size" -> _)
    s"""${Helpers.causal}
       |
       |def run(tokens):
       |    w = read_weights("x_weights.csv")
       |    ones = [1] * len(tokens)
       |    positions = range(len(tokens))
       |${body.stripTrailing.linesIterator.map("    " + _).mkString("\n")}
       |    return choose_labels(w, ${tables.map((f, n) => s"$f(w, \"$n\", $n)").mkString(", ")})
       |""".stripMargin
  private val symbols = "feature,value,F,T\n" + ("<s>" :: letters).map(l => s"tokens,$l,0,0\n").mkString

  /** Random programs: two to four closest matches with keys and queries from letters, positions, counts and tables. */
  private final class Generator(r: Random):
    private val body = StringBuilder()
    private val kinds = scala.collection.mutable.LinkedHashMap("tokens" -> 't', "positions" -> 'n')
    private var n = 0
    private def name(s: String) = { n += 1; s"$s$n" }
    private def pick[A](xs: Seq[A]): A = xs(r.nextInt(xs.length))
    private def constants(kind: Char): List[String] = kind match
      case 't' => List("\"a\"", "\"b\"", "\"c\"", "\"<s>\"")
      case 'c' => List("0", "1", "2")
      case _   => List("0", "1", "2", "3", "5", "9")
    private def set(kind: Char) = r.shuffle(constants(kind)).take(1 + r.nextInt(constants(kind).length)).mkString("{", ", ", "}")
    private def condition(x: String, kind: Char) =
      if kind == 'n' && r.nextInt(3) == 0 then s"$x ${pick(List("<", ">="))} ${pick(constants(kind))}" else s"$x in ${set(kind)}"
    private def finite = kinds.collect { case (v, k) if k != 'n' => v }.toSeq
    /** Letters most of the time. */
    private def vector() = if r.nextInt(3) < 2 then "tokens" else pick(kinds.keys.toSeq)

    private def predicate(q: String, k: String): String =
      val p = name("p")
      body ++= s"def $p(q, k):\n"
      for i <- 0 to r.nextInt(3) do
        body ++= s"    ${if i == 0 then "if" else "elif"} ${condition("q", kinds(q))}:\n        return ${condition("k", kinds(k))}\n"
      if r.nextBoolean() then body ++= s"    return ${condition("k", kinds(k))}\n"
      p
    private def table(vs: String*): String =
      val (f, out) = (name("f"), name("c"))
      val ps = vs.indices.map(i => s"x$i")
      body ++= s"def $f(${ps.mkString(", ")}):\n"
      for i <- 0 to r.nextInt(2) do
        body ++= s"    ${if i == 0 then "if" else "elif"} ${ps.zip(vs).map((p, v) => condition(p, kinds(v))).mkString(pick(List(" and ", " or ")))}:\n        return ${r.nextInt(3)}\n"
      body ++= s"    return ${r.nextInt(3)}\n"
      val ks = vs.indices.map(i => s"k$i").mkString(", ")
      body ++= s"$out = [$f($ks) for $ks in ${if vs.length == 1 then vs.head else vs.mkString("zip(", ", ", ")")}]\n"
      kinds(out) = 'c'
      out
    private def closest(): String =
      val (q, k, v) = (vector(), vector(), pick(finite))
      val (p, s, out) = (predicate(q, k), name("s"), name("t"))
      body ++= s"$s = select_closest($k, $q, $p)\n$out = aggregate($s, $v)\n"
      kinds(out) = kinds(v)
      out
    private def sum(): String =
      val (q, k) = (vector(), vector())
      val (p, s, out) = (predicate(q, k), name("s"), name("n"))
      body ++= s"$s = select($k, $q, $p)\n$out = aggregate_sum($s, ones)\n"
      kinds(out) = 'n'
      out

    def program(): (String, String) =
      for _ <- 0 to r.nextInt(3) do pick(List(() => table(vector()), () => sum(), () => closest()))()
      val t = closest()
      val last = table(t, "tokens")
      val fs = kinds.toList.filter(_._2 != 'n')
      val csv = StringBuilder("feature,value,F,T\n")
      for (v, k) <- fs; x <- if k == 't' then List("a", "b", "c", "<s>") else List("0", "1", "2") do
        val top = if v == last || v == t then 40 else 9
        csv ++= s"$v,$x,${r.nextInt(top)},${r.nextInt(top)}\n"
      (source(body.toString, fs.map(_._1), Nil), csv.toString)

  test("random programs: the translation for every length agrees with the evaluator on all short and on random long words") {
    val (programs, seed) = (sys.env.getOrElse("RASPV_CLOSEST_PROGRAMS", "200").toInt, sys.env.getOrElse("RASPV_CLOSEST_SEED", "1").toInt)
    val dump = sys.env.get("RASPV_CLOSEST_DUMP").map(Path.of(_)) // for a comparison with Python
    var (varied, races, matters, answers) = (0, 0, 0, 0L)
    for i <- 0 until programs do
      val r = Random(java.util.SplittableRandom(seed * 100003L + i).nextLong())
      val (text, csv) = Generator(r).program()
      val p = TransformerPrograms.parse(text, csv, "T")
      assertEquals(p.maxLength, None)
      val d = try ToCrasp.direct(p) catch case e: VariantError => fail(s"program $i: ${e.getMessage}\n$text")
      val (run, other) = (evaluator(p), translated(d))
      val ws = words(6) ++ long(r, 40) // with all prefixes
      val as = ws.map(run)
      for (w, a) <- ws.zip(as) do
        val b = other(w)
        if a != b then fail(s"program $i on ${w.take(a.indices.find(j => a(j) != b(j)).get + 1).mkString}\n$text")
        answers += a.length
      if as.flatten.distinct.length == 2 then varied += 1
      if d.races.nonEmpty then
        races += 1
        // Would it be noticed if no letter were its own closest match after an earlier one?
        val never = lustre(d, tamper(_, { case BinaryOp(Op.Lt, _, _) => BoolLiteral(false) }))
        if ws.zip(as).exists((w, a) => never(w) != a) then matters += 1
      for f <- dump do
        Files.writeString(f.resolve(s"p$i.py"), text)
        Files.writeString(f.resolve(s"p${i}_weights.csv"), csv)
        Files.writeString(f.resolve(s"p$i.txt"), ws.zip(as).map((w, a) => s"${w.mkString} ${if a.last then "T" else "F"}\n").mkString)
    println(s"$programs random programs, $answers answers; $varied accept some of the words and reject others; $races need Lustre, " +
      s"and in $matters of them a letter that chooses itself after an earlier match changes an answer")
    assert(varied * 3 > programs && races * 10 > programs && matters * 4 > races)
  }

  /** The program with other definitions of the races: change applies to the comparison or counter inside them. */
  private def tamper(p: raspv.lustre.Program, change: PartialFunction[Expr, Expr]): raspv.lustre.Program =
    def go(e: Expr): Expr = change.applyOrElse(e, (_: Expr) match
      case BinaryOp(op, l, r)  => BinaryOp(op, go(l), go(r))
      case IfThenElse(c, a, b) => IfThenElse(go(c), go(a), go(b))
      case x                   => x)
    p.copy(nodes = p.nodes.map { n =>
      val counters = n.equations.map(_.lhs).filter(_.startsWith("__SINCE_"))
      val rules = counters.map(_.stripPrefix("__SINCE_").stripSuffix("__"))
      n.copy(equations = n.equations.map(e => if (counters ++ rules).contains(e.lhs) then Equation(e.lhs, go(e.rhs)) else e)) })

  private def read(name: String) = TransformerPrograms.read(file(name), "T")
  /** The closest match by the rule, from the words alone: does the last a look at an a? */
  private def nearestOwn(w: Vector[String]): Boolean =
    val at = w.indices.filter(i => w(i) != "c")
    w.last == "a" && { val before = at.filter(_ < w.length - 1).lastOption
      before.forall(j => w(j) == "a" || w.length - 1 - j > at.length) }

  test("the test programs, their translations and the references have the languages that they should") {
    val r = Random(7)
    val ws = words(9) ++ long(r, 300)
    def prefixes(f: Vector[String] => Boolean): Answers = w => w.indices.map(i => f(w.take(i + 1))).toVector
    def same(f: Answers, g: Answers, clue: String, ws: Seq[Vector[String]] = ws) = for w <- ws do assertEquals(f(w), g(w), s"$clue on ${w.mkString}")
    for name <- List("nearest-own.py", "nearest-own.same.py") do
      val d = ToCrasp.direct(read(name))
      assertEquals(d.races.length, 1, name)
      assert(!d.races.head.bos)
      same(evaluator(read(name)), prefixes(nearestOwn), name)
      same(translated(d), prefixes(nearestOwn), name)
    def reference(f: String): Answers = crasp(Direct(Parser.parse(Files.readString(file(f))), Nil))
    // The reference of at most four matches is right up to 9 letters, and wrong on a word of 10.
    same(reference("nearest-own.crasp"), prefixes(nearestOwn), "nearest-own.crasp", words(9))
    val bad = ("bbbb" + "ccccc" + "a").map(_.toString).toVector
    assertEquals((reference("nearest-own.crasp")(bad).last, nearestOwn(bad)), (false, true))
    for w <- ws; i <- w.indices do if reference("nearest-own.crasp")(w)(i) then assert(nearestOwn(w.take(i + 1)))
    same(reference("ends-a.crasp"), prefixes(_.last == "a"), "ends-a")
    // In these programs the choice follows from finitely many values: they are C-RASP.
    val ab = List("a", "b")
    val two = words(9, ab) ++ long(r, 100).map(_.map(x => if x == "c" then "b" else x))
    for (name, ref, f) <- List[(String, Path, Vector[String] => Boolean)](
        ("self-match.py", file("self-match.crasp"), _.contains("a")),
        ("no-bos-match.py", root.resolve("benchmarks/learning/reference/classic/contains-ab.crasp"), _.mkString.contains("ab"))) do
      val d = ToCrasp.direct(read(name))
      assertEquals(d.races, Nil, name)
      same(evaluator(read(name)), prefixes(f), name, two)
      same(crasp(d), prefixes(f), name, two)
      same(crasp(Direct(Parser.parse(Files.readString(ref)), Nil)), prefixes(f), name, two)
  }

  /** A program whose letters in `keys` are looked for by the letters in `queries`; it accepts where the letter seen is an a. */
  private def looking(queries: String, keys: String): Program =
    TransformerPrograms.parse(source(s"""def p(q, k):
      |    return q in $queries and k in $keys
      |s = select_closest(tokens, tokens, p)
      |t = aggregate(s, tokens)
      |""".stripMargin, List("t"), Nil), symbols + "t,a,0,1\nt,b,1,0\nt,c,1,0\nt,<s>,1,0\n", "T")

  test("the comparison notices planted errors") {
    val ws = words(7) ++ long(Random(5), 200)
    def noticed(f: Answers, g: Answers) = ws.exists(w => f(w) != g(w))
    val withBos = looking("{\"a\"}", "{\"a\", \"b\", \"<s>\"}")
    val without = looking("{\"a\"}", "{\"a\", \"b\"}")
    for (p, bos) <- List(withBos -> true, without -> false) do
      val (d, run) = (ToCrasp.direct(p), evaluator(p))
      assertEquals(d.races.map(_.bos), List(bos))
      assert(!noticed(run, lustre(d)))
      val one = IntLiteral(1)
      val errors = List[(String, PartialFunction[Expr, Expr])](
        "a tie goes to the letter itself" -> { case BinaryOp(Op.Lt, l, r) => BinaryOp(Op.Le, l, r) },
        "never itself after an earlier match" -> { case BinaryOp(Op.Lt, _, _) => BoolLiteral(false) },
        "always itself" -> { case BinaryOp(Op.Lt, _, _) => BoolLiteral(true) },
        "the counter does not start again" -> { case IfThenElse(_, _, e) => e },
        "the counter starts again one late" -> { case IfThenElse(c, _, e) => IfThenElse(c, IntLiteral(0), e) },
        "the counter starts one too high" -> { case BinaryOp(Op.Arrow, _, e) => BinaryOp(Op.Arrow, IntLiteral(2), e) },
        "the match itself is not counted" -> { case BinaryOp(Op.Lt, l, r) => BinaryOp(Op.Lt, BinaryOp(Op.Sub, l, one), r) },
        "without an earlier match not itself" -> { case BinaryOp(Op.Eq, _, _) => BoolLiteral(false) })
      for (what, change) <- errors do
        // With BOS there is always an earlier match; without, the distance to the start of the word has no meaning.
        val same = if bos then what.startsWith("without") else what.contains("too high")
        assertEquals(noticed(run, lustre(d, tamper(_, change))), !same, s"$what, BOS $bos")
      // BOS forgotten, or taken for a match.
      assert(noticed(run, lustre(d.copy(races = d.races.map(_.copy(bos = !bos))))), s"BOS $bos")
    // An error in the program: another set of keys.
    assert(noticed(evaluator(without), lustre(ToCrasp.direct(withBos))))
  }

  test("the property for Kind2 compares the two programs") {
    val (a, b) = (ToCrasp.direct(read("nearest-own.py")), ToCrasp.direct(read("nearest-own.same.py")))
    val cut = Direct(Parser.parse(Files.readString(file("nearest-own.crasp"))), Nil)
    def holds(x: Direct, y: Direct, c: Comparison, w: Vector[String]): Boolean =
      val p = Direct.compare(x, "Out", y, "Out", c)
      val code = p.alphabetMap.map(_.swap)
      val r = LustreRun(p.lustre, p.checkNode, (w.map(code) ++ List(p.eos, p.eternity)).map(_.toLong))
      w.indices.forall(r.value(Properties.CheckVar, _) == true)
    val bad = ("bbbb" + "ccccc" + "a").map(_.toString).toVector
    for w <- words(6) ++ long(Random(3), 100) do
      assert(holds(a, b, Comparison.Equal, w), w.mkString)
      assert(holds(cut, a, Comparison.Subset, w), w.mkString)
    assertEquals(List(holds(a, cut, Comparison.Equal, bad), holds(cut, a, Comparison.Equal, bad), holds(a, cut, Comparison.Equal, bad.drop(1))),
      List(false, false, true))
    // A bound taken from the other program keeps the races.
    val short = ToCrasp.restrict(a.crasp, "Out", 10)
    val cutAt10 = lustreOf(a.copy(crasp = short), short.boolRules.last.name)
    for w <- words(5) ++ long(Random(4), 60) :+ bad; (x, i) <- cutAt10(w).zipWithIndex do
      assertEquals(x, i < 10 && nearestOwn(w.take(i + 1)), w.take(i + 1).mkString)
    // Kind2 reads names of the two programs apart, and each of them has its own counter.
    val text = Printer.program(Direct.compare(a, "Out", b, "Out", Comparison.Equal).lustre)
    assertEquals("__SINCE_\\w+: int".r.findAllIn(text).length, 2)
  }

  private def loaded(f: String, maxLength: Option[Int] = None) =
    VariantCli.load(file(f).toString, VariantCli.Source(Some("T"), "accept", "Out", maxLength, "auto"))
  /** The exit code of `rasp verify equivalent` without --route, and the line that names the route. */
  private def byDefault(a: String, b: String, kind2: String, args: String*): (Int, String) =
    val err = java.io.ByteArrayOutputStream()
    val saved = System.err
    System.setErr(java.io.PrintStream(err))
    val code =
      try Console.withOut(java.io.ByteArrayOutputStream())(Cli.main(List("rasp", "verify", "equivalent", a, b, "--kind2", kind2) ++ args))
      finally System.setErr(saved)
    (code, err.toString.linesIterator.filter(_.startsWith("route:")).mkString("; "))

  private def verdict(relation: String, a: VariantCli.Loaded, b: VariantCli.Loaded, route: String = "kind2", kind2: String = "/no/kind2") =
    val out = java.io.ByteArrayOutputStream()
    val code = Console.withOut(out)(VariantCli.verify(a, b, relation, Some(route), 120, 5000, Some(kind2), None, None))
    (out.toString.linesIterator.toList.lastOption.getOrElse(""), code)

  test("without C-RASP the other routes and translations say so, and a length bound works as before") {
    val (p, same) = (loaded("nearest-own.py"), loaded("nearest-own.same.py"))
    for route <- List("chc", "kind2-ts") do
      val (last, code) = verdict("equivalent", p, same, route)
      assert(code == 1 && last.startsWith("UNSUPPORTED") && last.contains("only --route kind2"), last)
    assert(intercept[VariantError](p.crasp()).getMessage.contains("its own closest match"))
    assertEquals(verdict("equivalent", loaded("nearest-own.py", Some(7)), loaded("nearest-own.same.py", Some(7))), ("PROVED", 0))
    assertEquals(Console.withOut(java.io.ByteArrayOutputStream())(VariantCli.check(p, 1000, 50, 40, 1)), 0)
    // With a bound the translation is C-RASP.
    val bounded = loaded("nearest-own.py", Some(8))
    val e = Evaluator(Parser.parse(ToCrasp.show(bounded.crasp())))
    for n <- 1 to 9; w <- words(n).take(3000) do assertEquals(e.accepts(w), n <= 8 && nearestOwn(w), w.mkString)
  }

  test("letters that are their own closest match: proofs for every length and a counterexample") {
    val kind2 = Path.of(sys.env.getOrElse("KIND2_BIN", root.resolve("kind2/bin/kind2").toString))
    assume(Files.isRegularFile(kind2), "Kind2 is not installed")
    // The verdict of a solver goes to the standard output of the process, so only the exit code is compared.
    def check(relation: String, a: String, b: String, expected: Int) =
      assertEquals(verdict(relation, loaded(a), loaded(b), kind2 = kind2.toString)._2, expected, s"$relation $a $b")
    check("equivalent", "self-match.py", "self-match.crasp", 0)
    check("subset", "nearest-own.py", "ends-a.crasp", 0)
    // Kind2 does not decide nearest-own.py against nearest-own.same.py within 120 s.
    check("subset", "nearest-own.crasp", "nearest-own.py", 0)
    check("equivalent", "nearest-own.py", "nearest-own.crasp", 2)
  }

  test("without --route: Eldarica and Z3, and Kind2 for what only Kind2 reads") {
    val eldarica = Path.of(sys.env.getOrElse("ELDARICA_BIN", root.resolve("eldarica/eld").toString))
    val kind2 = Path.of(sys.env.getOrElse("KIND2_BIN", root.resolve("kind2/bin/kind2").toString))
    assume(Files.isRegularFile(eldarica) && Files.isRegularFile(kind2), "Eldarica or Kind2 is not installed")
    val classic = root.resolve("benchmarks/learning/reference/classic/dyck-1.crasp").toString
    val dyck = root.resolve("benchmarks/variants/rasp-l/dyck-1.py").toString
    assertEquals(byDefault(dyck, classic, "/no/kind2"), (0, "route: chc"))
    assertEquals(byDefault(dyck, classic, "/no/kind2", "--outputs", "sequence", "--function", "accept"), (0, "route: chc"))
    assertEquals(byDefault(dyck, classic, kind2.toString, "--route", "kind2"), (0, ""))
    // The distance to the last match has no C-RASP form.
    val (code, route) = byDefault(file("nearest-own.py").toString, file("nearest-own.crasp").toString, kind2.toString)
    assertEquals(code, 2)
    assert(route.startsWith("route: kind2, since") && route.contains("closest match"), route)
    // A constant beyond 32 bits: the same rule in both programs.
    val folder = Files.createTempDirectory("raspv-route-")
    try
      val (a, b) = (folder.resolve("a.crasp"), folder.resolve("b.crasp"))
      Files.writeString(a, "ALPHABET: a b\nA = #a\nB = A <= 3000000000\nOut = B & a\n")
      Files.writeString(b, "ALPHABET: a b\nA = #a\nB = A <= 3000000000\nOut = a & B\n")
      val (code, route) = byDefault(a.toString, b.toString, kind2.toString)
      assertEquals(code, 0)
      assert(route.startsWith("route: kind2, since") && route.contains("32 bits"), route)
      assertEquals(byDefault(a.toString, b.toString, kind2.toString, "--route", "chc"), (1, ""))
    finally { folder.toFile.listFiles.foreach(f => Files.delete(f.toPath)); Files.delete(folder) }
  }
