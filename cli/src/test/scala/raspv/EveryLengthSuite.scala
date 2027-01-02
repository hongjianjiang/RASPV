package raspv

import java.nio.file.{Files, Path}
import scala.util.Random
import raspv.crasp.{Parser, Properties, ToLustre}
import raspv.drasp.Sequence
import raspv.lustre.{Equation, Horn, LustreType, Node, Parameter, Program as Lustre}
import raspv.variants.*
import VariantCli.Source

/** `rasp verify --outputs sequence` without a length bound: the outputs in Lustre against runs of the programs. */
class EveryLengthSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(10, "min")
  private val root = Path.of("..").toAbsolutePath.normalize
  private val dir = root.resolve("benchmarks/variants/sequences")
  private val source = Source(None, "accept", "Out", None, "auto")

  private def words(letters: Seq[String], n: Int) = VariantCli.words(letters.toList).takeWhile(_.length <= n).map(_.toVector).toVector
  private def long(r: Random, letters: Seq[String], n: Int) =
    Vector.fill(n)(Vector.fill(6 + r.nextInt(25))(letters(r.nextInt(letters.length))))

  private def load(file: Path, s: Source = source): EveryLength =
    val t = VariantCli.loadSequence(file.toString, s)()
    VariantCli.loadEveryLength(file.toString, s, t, t.letters.zip(t.symbols).toMap)
  private def written(name: String, text: String): EveryLength =
    val f = Files.createTempFile("raspv-sequence-", name)
    try { Files.writeString(f, text); load(f) } finally Files.delete(f)

  /** The outputs of the Lustre encoding at every position, without a solver. */
  private def encoded(e: EveryLength, swapped: Boolean = false): Vector[String] => Vector[String] =
    val codes = ToLustre.alphabetMap(e.alphabet)
    val c = e.encode("IN", codes, "p_")
    val symbols = c.symbols.toList.sortBy(_._1)
    val exprs = if swapped then symbols.map(_._2).tail :+ symbols.head._2 else symbols.map(_._2)
    val outs = exprs.zipWithIndex.map((s, i) => Equation(s"s_$i", s)) ++ c.number.map(Equation("n", _))
    val node = Node("main", List(Parameter("IN", LustreType.Int)), List(Parameter(outs.head.lhs, if c.number.isDefined && symbols.isEmpty then LustreType.Int else LustreType.Bool)),
      c.locals ++ outs.tail.map(q => Parameter(q.lhs, LustreType.Bool)), Nil, c.equations ++ outs, Nil)
    w =>
      val run = LustreRun(Lustre(c.nodes :+ node), "main", w.map(codes(_).toLong))
      w.indices.map { i =>
        if c.number.isDefined then run.value("n", i).toString
        else CraspOutputs.show(symbols.indices.toList.filter(k => run.value(s"s_$k", i) == true).map(symbols(_)._1)) }.toVector

  private def different(e: EveryLength, ws: Seq[Vector[String]], swapped: Boolean = false): Option[String] =
    val f = encoded(e, swapped)
    // A program that stops with an error gives no earlier outputs either.
    def run(w: Vector[String]) =
      val all = e.transducer.run(w)
      if all.contains("ERROR") then w.indices.map(i => e.transducer.run(w.take(i + 1)).last).toVector else all
    ws.find(w => f(w) != run(w)).map(w => s"${w.mkString(" ")}: Lustre ${f(w).mkString(" ")}, program ${run(w).mkString(" ")}")

  /** The first difference that running both programs finds is as short as that of the product. */
  private def productDiffers(a: EveryLength, b: EveryLength, n: Int, clue: => String): Boolean =
    val codes = ToLustre.alphabetMap(a.alphabet)
    val letters = a.alphabet.toVector.sorted
    val theirs = Horn(Sequence.product(a, b, false, codes), Properties.CompareNode, letters.map(codes)).shortestViolation(maxLength = n).map(_.map(letters).toVector)
    val mine = words(letters, n).find(w => a.transducer.run(w) != b.transducer.run(w))
    assertEquals(theirs.map(_.length), mine.map(_.length), clue)
    for w <- theirs do
      val (u, v) = (a.transducer.run(w), b.transducer.run(w))
      assert(u.last != v.last && (u.init == v.init || (u ++ v).contains("ERROR")), clue)
    mine.isDefined

  // -- the example programs ----------------------------------------------------------------------------------------

  private def dyck(w: String): Int =
    val depths = w.scanLeft(0)((d, x) => if x == 'a' then d + 1 else d - 1)
    if depths.min < 0 then 0 else if depths.last == 0 then 1 else 2
  private val tasks = Map[String, String => Int](
    "balance" -> (w => w.count(_ == 'a') - w.count(_ == 'b')),
    "dyck-labels" -> dyck,
    "majority" -> (w => (w.count(_ == 'a') compare w.count(_ == 'b')) match { case 0 => 0; case c if c > 0 => 1; case _ => 2 }),
    "new-letter" -> (w => if w.init.contains(w.last) then 0 else 1),
    "occurrences" -> (w => w.count(_ == w.last)),
    "position-mod-3" -> (w => w.length % 3),
    "previous-letter" -> (w => if w.length == 1 then 0 else "ab".indexOf(w(w.length - 2)) + 1))
  private lazy val examples: List[(String, EveryLength)] =
    val files = dir.toFile.list.toList.sorted.filter(f => tasks.contains(f.takeWhile(_ != '.')) && !f.endsWith(".csv"))
    files.map(f => f -> load(dir.resolve(f)))

  test("the example programs and their Lustre give the outputs of their definitions") {
    assertEquals(examples.length, 30)
    val r = Random(1)
    for (f, e) <- examples do
      val define = tasks(f.takeWhile(_ != '.'))
      val letters = e.alphabet.toVector.sorted
      val ws = words(letters, if letters.length == 2 then 8 else 5) ++ long(r, letters, 20)
      for w <- ws do assertEquals(e.transducer.run(w), w.indices.map(i => define(w.take(i + 1).mkString).toString).toVector, s"$f ${w.mkString}")
      assertEquals(different(e, ws), None, f)
  }

  test("any two example programs: the property fails exactly where their outputs differ, and first as early") {
    var (differ, same) = (0, 0)
    for (f, a) <- examples; (g, b) <- examples if a.alphabet == b.alphabet && f < g do
      val task = f.takeWhile(_ != '.') == g.takeWhile(_ != '.')
      if productDiffers(a, b, 6, s"$f $g") then { differ += 1; assert(!task, s"$f $g") } else { same += 1; assert(task, s"$f $g") }
    assertEquals((differ, same), (259, 51))
  }

  test("exchanged outputs are noticed") {
    for (f, e) <- examples if !e.isNumber do assert(different(e, words(e.alphabet.toVector.sorted, 4), swapped = true).isDefined, f)
  }

  // -- random programs ---------------------------------------------------------------------------------------------

  private def pick[A](r: Random, xs: A*): A = xs(r.nextInt(xs.length))

  /** Programs of the original RASP with selectors that see earlier letters, and some that stop with an error. */
  private def rasp(r: Random): String =
    val lines = scala.collection.mutable.ListBuffer("# alphabet: a b", "causal = select(indices, indices, <=);", "s0 = 1 if tokens == \"a\" else 2;",
      "t0 = tokens;", "b0 = tokens == \"b\";")
    val (numbers, texts, bits) = (scala.collection.mutable.ListBuffer("s0", "indices"), scala.collection.mutable.ListBuffer("t0"), scala.collection.mutable.ListBuffer("b0"))
    def number() = pick(r, numbers.toSeq*)
    def text() = pick(r, texts.toSeq*)
    def bit() = pick(r, bits.toSeq*)
    def selector() = pick(r, "select(tokens, tokens, ==) and causal", s"select(${bit()}, True, ==) and causal", "select(indices, indices - 1, ==)",
      "select(indices, 0, ==)", s"select(${text()}, \"a\", ==) and causal", "select(indices, indices, <)", "causal", s"select(${bit()}, ${bit()}, !=) and causal")
    for i <- 1 to 2 + r.nextInt(4) do r.nextInt(9) match
      case 0 => lines += s"s$i = selector_width(${selector()});"; numbers += s"s$i"
      case 1 => lines += s"s$i = ${number()} ${pick(r, "+", "-")} ${number()};"; numbers += s"s$i"
      case 2 => lines += s"b$i = ${number()} ${pick(r, "==", "<", ">=", "!=")} ${pick(r, "1", "2", "0", number())};"; bits += s"b$i"
      case 3 => lines += s"b$i = ${bit()} ${pick(r, "and", "or")} not ${bit()};"; bits += s"b$i"
      case 4 => lines += s"b$i = has_focus(${selector()});"; bits += s"b$i"
      case 5 => lines += s"t$i = aggregate(${pick(r, "select(indices, indices - 1, ==)", "select(indices, 0, ==)")}, ${text()}, \"-\");"; texts += s"t$i"
      case 6 => lines += s"t$i = ${text()} if ${bit()} else ${pick(r, "\"c\"", text())};"; texts += s"t$i"
      case 7 => lines += s"s$i = ${pick(r, "indicator(" + bit() + ")", "indices % 2", "round((indices + 1) * aggregate(causal, indicator(" + bit() + ")))")};"; numbers += s"s$i"
      case _ => lines += s"s$i = aggregate(${selector()}, indicator(${bit()}));"; numbers += s"s$i"
    val (n, t, b) = (numbers.last, texts.last, bits.last)
    lines += "out = ".replace("out", "answer") + pick(r, n, n, t, b, s"$t if $b else \"c\"", s"$n if $b else 7", s"$n / ${pick(r, numbers.toSeq*)}", s"$t if $b else 1") + ";"
    lines.mkString("\n") + "\n"

  private def raspL(r: Random): String =
    val lines = scala.collection.mutable.ListBuffer("v0 = x")
    val (finite, all) = (scala.collection.mutable.ListBuffer("v0"), scala.collection.mutable.ListBuffer("v0"))
    def f() = pick(r, finite.toSeq*)
    def a() = pick(r, all.toSeq*)
    for i <- 1 to 2 + r.nextInt(4) do
      val (small, body) = r.nextInt(8) match
        case 0 => (true, s"shift_right(${f()}, ${1 + r.nextInt(3)}, default=${r.nextInt(3)})")
        case 1 => (false, s"num_prev(${f()}, ${f()})")
        case 2 => (true, s"has_seen(${f()}, ${f()})")
        case 3 => (false, s"cumsum(${f()} == ${r.nextInt(3)})")
        case 4 => (false, s"${a()} ${pick(r, "+", "-")} ${a()}")
        case 5 => (true, s"${a()} ${pick(r, "==", "<", "<=")} ${a()}")
        case 6 => (true, s"kqv(${f()}, ${f()}, ${f()}, ${pick(r, "equals", "leq")}, default=0, reduction=\"${pick(r, "max", "min")}\")")
        case _ => (true, s"where(${f()} == ${r.nextInt(2)}, ${f()}, ${f()} + 1)")
      lines += s"v$i = $body"
      if small then finite += s"v$i"
      all += s"v$i"
    s"alphabet = {\"a\": 0, \"b\": 1}\n\n\ndef accept(x):\n${lines.map("    " + _).mkString("\n")}\n    return ${all.last}\n"

  private def sRasp(r: Random): String =
    val lines = scala.collection.mutable.ListBuffer("alphabet a b", "v0 = symbol a", "v1 = symbol b")
    val (bits, all) = (scala.collection.mutable.ListBuffer("v0", "v1"), scala.collection.mutable.ListBuffer("v0", "v1", "pos"))
    def b() = pick(r, bits.toSeq*)
    def a() = pick(r, all.toSeq*)
    for i <- 2 to 3 + r.nextInt(4) do
      val (bit, body) = r.nextInt(7) match
        case 0 => (false, s"psum(${b()})")
        case 1 => (true, s"${pick(r, "leftmost", "rightmost")}(${b()}@j ${pick(r, "&", "|")} ${b()}@i, ${b()}@j)")
        case 2 => (true, s"rightmost(pos@j = pos@i - ${1 + r.nextInt(3)}, ${b()}@j)")
        case 3 => (true, s"${a()} ${pick(r, "<", "=", ">=")} ${a()}")
        case 4 => (false, s"${a()} ${pick(r, "+", "-")} ${a()}")
        case 5 => (false, s"${b()} ? ${a()} : ${a()}")
        case _ => (true, s"pos % ${2 + r.nextInt(2)} = ${r.nextInt(2)} | ${b()} & !${b()}")
      lines += s"v$i = $body"
      if bit then bits += s"v$i"
      all += s"v$i"
    lines.mkString("\n") + s"\noutput ${pick(r, all.last, bits.last)}\n"

  private def crasp(r: Random): String =
    val b = List("A", "B", "!A", "a", "b", "%2=1")
    val base = "ALPHABET: a b\n\nA = a & 1 <= K | C <= D\nB = b | E = 1\n\nC = #a\nD = #B2\nE = #<(1) a\nK = #<(1,2) b\nB2 = b & !%2=0\n"
    base + (r.nextInt(3) match
      case 0 => s"Out = ${pick(r, b*)} & ${pick(r, b*)}\n"
      case 1 => s"Out = C ${pick(r, "+", "-")} ${pick(r, "D", "E", "K")}\n"
      case _ => s"Out_x = ${pick(r, b*)}\nOut_y = ${pick(r, b*)} & !A\nOut_7 = C = D\n")

  private def randomPrograms(seed: Int, n: Int): (List[(String, EveryLength)], List[String]) =
    val made = List.tabulate(n) { i =>
      val r = Random(java.util.SplittableRandom(seed * 100003L + i).nextLong())
      val (name, text) = pick(r, (".rasp", rasp(r)), (".rasp", rasp(r)), (".py", raspL(r)), (".srasp", sRasp(r)), (".crasp", crasp(r)))
      try Right(text -> written(name, text)) catch case e: VariantError => Left(s"$name: ${e.getMessage}") }
    (made.collect { case Right(x) => x }, made.collect { case Left(m) => m })

  for seed <- 1 to 4 do test(s"random programs: the Lustre gives the outputs of the programs, and the property their differences ($seed)") {
    val (programs, refused) = randomPrograms(seed, 150)
    assert(programs.length >= 90, s"${programs.length} read; refused:\n${refused.distinct.take(9).mkString("\n")}")
    val r = Random(seed)
    val ws = words(List("a", "b"), 6)
    for (text, e) <- programs do assertEquals(different(e, ws ++ long(r, List("a", "b"), 6)), None, text)
    var (differ, same) = (0, 0)
    for (((s, a), i) <- programs.zipWithIndex; (t, b) <- List(programs((i * 7 + 1) % programs.length), (s, a))) do
      if productDiffers(a, b, 5, s"$s\n$t") then differ += 1 else same += 1
    assert(differ >= 50 && same >= 90, (differ, same))
  }

  test("random Transformer Programs: the Lustre gives the labels") {
    val head = Files.readString(dir.resolve("majority.transformer.py")).split("def run\\(")(0)
    for i <- 0 until 60 do
      val r = Random(java.util.SplittableRandom(900L + i).nextLong())
      def set() = r.shuffle(List("\"a\"", "\"b\"", "\"<s>\"")).take(1 + r.nextInt(3)).mkString("{", ", ", "}")
      def weights() = List.fill(3)(pick(r, 0, 0, 1, -1, 2)).mkString(",")
      val run = s"""def run(tokens):
        |    weights = read_weights("p_weights.csv")
        |    ones = [1] * len(tokens)
        |
        |    def near(query, key):
        |        if query == "a":
        |            return key in ${set()}
        |        return key in ${set()}
        |
        |    nearest = select_closest(tokens, tokens, near)
        |    value = aggregate(nearest, tokens)
        |
        |    def chosen(query, key):
        |        return key in ${set()}
        |
        |    some = select(${pick(r, "tokens", "value")}, tokens, chosen)
        |    count = aggregate_sum(some, ones)
        |    return choose_labels(
        |        weights,
        |        by_value(weights, "tokens", tokens),
        |        by_value(weights, "value", value),
        |        by_size(weights, "ones", ones),
        |        by_size(weights, "count", count),
        |    )
        |""".stripMargin
      val csv = "feature,value,x,y,z\n" + (for v <- List("tokens", "value"); a <- List("a", "b", "<s>") yield s"$v,$a,${weights()}\n").mkString +
        s"ones,_,${weights()}\ncount,_,${weights()}\n"
      val folder = Files.createTempDirectory("raspv-sequence-")
      try
        Files.writeString(folder.resolve("p.py"), head + run)
        Files.writeString(folder.resolve("p_weights.csv"), csv)
        val e = load(folder.resolve("p.py"))
        assertEquals(different(e, words(List("a", "b"), 7) ++ long(r, List("a", "b"), 10)), None, run + csv)
      finally { folder.toFile.listFiles.foreach(f => Files.delete(f.toPath)); Files.delete(folder) }
  }

  // -- the command -------------------------------------------------------------------------------------------------

  private def command(args: String*): (Int, String, String) =
    val (out, err) = (java.io.ByteArrayOutputStream(), java.io.ByteArrayOutputStream())
    val (o, e) = (System.out, System.err)
    System.setOut(java.io.PrintStream(out)); System.setErr(java.io.PrintStream(err))
    val code = try Console.withOut(out)(Cli.main(List("rasp", "verify", "equivalent") ++ args ++ List("--outputs", "sequence")))
      finally { System.setOut(o); System.setErr(e) }
    (code, out.toString.trim, err.toString)
  private def file(f: String) = dir.resolve(f).toString
  private def references(f: String) = dir.resolveSibling("references").resolve(f).toString

  test("programs that look ahead are refused with the reason, unless short words already differ") {
    for f <- List("hist", "double_hist", "sort", "reverse", "most_freq") do
      val (code, out, err) = command(references(s"$f.rasp"), references(s"$f.rasp"), "--max-words", "50")
      assertEquals(code, 1, out)
      assert(out.startsWith("UNSUPPORTED: '") && (out.contains("later position") || out.contains("length of the input")), out)
      assert(err.contains("pass --max-length N"), err)
    val (code, out, err) = command(references("sort.rasp"), references("reverse.rasp"), "--max-words", "50")
    assertEquals((code, out), (2, "REFUTED"), err)
    // With a length bound they are compared as before.
    assertEquals(command(references("sort.rasp"), references("sort.rasp"), "--max-length", "3")._2, "PROVED")
    val folder = Files.createTempDirectory("raspv-sequence-")
    try
      val name = "new-letter.transformer"
      Files.writeString(folder.resolve(s"$name.py"), Files.readString(dir.resolve(s"$name.py")).replace("here + 1", "len(keys)")
        .replace(Helpers.causal, Helpers.ahead))
      Files.copy(dir.resolve(s"${name}_weights.csv"), folder.resolve(s"${name}_weights.csv"))
      val p = folder.resolve(s"$name.py")
      Files.writeString(p, Files.readString(dir.resolve(s"$name.py")).replace(Helpers.causal, Helpers.ahead))
      assertEquals(command(p.toString, p.toString, "--max-words", "20")._2, "UNSUPPORTED: the attention of this program sees later positions")
    finally { folder.toFile.listFiles.foreach(f => Files.delete(f.toPath)); Files.delete(folder) }
  }

  test("what the comparison for every length does not read") {
    def refused(reason: String, args: String*) =
      val (code, out, err) = command(args*)
      assertEquals(code, 1)
      assert((out + err).contains(reason), out + err)
    val p = file("majority.py")
    refused("--count with --outputs sequence needs a length bound", p, p, "--count")
    refused("--min-length with --outputs sequence needs a length bound", p, p, "--min-length", "2")
    refused("--route search with --outputs sequence needs a length bound", p, p, "--route", "search")
    refused("different alphabets", p, file("new-letter.py"))
  }

  test("proofs for every length and counterexamples by Kind2") {
    val kind2 = Path.of(sys.env.getOrElse("KIND2_BIN", root.resolve("kind2/bin/kind2").toString))
    assume(Files.isRegularFile(kind2), "Kind2 is not installed")
    def check(a: String, b: String, expected: (Int, String)) =
      val (code, out, err) = command(file(a), file(b), "--route", "kind2", "--kind2", kind2.toString, "--max-words", "0", "--timeout", "60")
      assertEquals((code, out), expected, s"$a $b\n$err")
      if code == 2 then assert(err.contains("counterexample:") && err.contains("first program:"), err)
    check("previous-letter.rasp", "previous-letter.srasp", (0, "PROVED"))
    check("occurrences.py", "occurrences.crasp", (0, "PROVED"))
    check("majority.transformer.py", "majority.srasp", (0, "PROVED"))
    check("majority.py", "dyck-labels.rasp", (2, "REFUTED"))
    check("balance.rasp", "occurrences.py", (2, "REFUTED"))
  }
