package raspv

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import raspv.crasp.{Evaluator, Parser}
import raspv.variants.*

/** The original RASP: against recorded answers of its own interpreter, the C-RASP translation and the
  * search against ours, and what is refused. */
class RaspSuite extends munit.FunSuite:
  private val root = Path.of("..").toAbsolutePath.normalize
  private val dir = root.resolve("benchmarks/variants/rasp")
  /** Pairs name.rasp, name.txt; a line of name.txt is a word, a tab, and the value of the last s-op at the last
    * position: s:text, b:0 or b:1, n:integer, x:another number, or ERROR. RASPV_RASP_RECORDS names other pairs. */
  private val records = sys.env.get("RASPV_RASP_RECORDS").map(Path.of(_)).getOrElse(root.resolve("cli/src/test/resources/variants/rasp"))

  private def translated(p: Program): Seq[String] => Boolean =
    val e = Evaluator(Parser.parse(ToCrasp.show(ToCrasp(p))))
    w => e.accepts(w)

  private def needsBound(e: VariantError) = e.getMessage.contains("--max-length")

  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  test("the answers of the original interpreter") {
    var (programs, bounded, words) = (0, 0, 0)
    val refused = List.newBuilder[String]
    val wrong = List.newBuilder[String]
    for f <- Files.list(records).iterator.asScala.toList.sorted if f.toString.endsWith(".rasp") do
      val name = f.getFileName.toString
      val text = Files.readString(f)
      val rows = Files.readAllLines(Path.of(f.toString.stripSuffix("rasp") + "txt")).asScala.toList.map(_.split("\t", 2)).map(r => (r(0), r(1)))
      def read(label: Option[String], n: Option[Int]) = Rasp.parse(text, label = label, maxLength = n)
      // One acceptor per value; the last label is no value at all.
      val values = rows.map(_._2).distinct.filter(v => v != "ERROR" && !v.startsWith("x:")).take(6)
      val labels = values.map(v => (Option(v.drop(2)), (x: String) => x.drop(2) == v.drop(2) && x != "ERROR" && !x.startsWith("x:"))) ++
        (if rows.exists(_._2.startsWith("s:")) then Nil else List((Option.empty[String], (x: String) => x != "ERROR" && x.drop(2) != "0")))
      val began = System.nanoTime()
      try
        var n = Option.empty[Int]
        val ps = labels.map { (l, holds) =>
          def compile(n: Option[Int]) = { val p = read(l, n); (p, translated(p), holds, l) }
          try compile(n) catch case e: VariantError if n.isEmpty && needsBound(e) => { n = Some(8); compile(n) } }
        programs += 1
        if n.isDefined then bounded += 1
        for (p, crasp, holds, l) <- ps do
          val run = Interpreter(p)
          val letter = p.alphabet.map((v, x) => v.toString.tail -> x).toMap
          for (w, v) <- rows if n.forall(w.length <= _) do
            val word = w.map(c => letter(c.toString))
            words += 1
            if run.accepts(word) != holds(v) then wrong += s"$name, label $l: interpreter on $w, which has $v"
            else if crasp(word) != holds(v) then wrong += s"$name, label $l: C-RASP on $w, which has $v"
        val (p, _, holds, l) = ps.head
        val letters = p.letters.toVector
        val k = 5
        def machine() = Search.CoreMachine(p, letters, k)
        val accepted = Search.run(() => machine(), () => machine(), letters, k, _ && _, true, 60).counts.get.map(_._1).sum
        val expected = VariantCli.words(p.letters).takeWhile(_.length <= k).count(Interpreter(p).accepts)
        if accepted != expected then wrong += s"$name: the search accepts $accepted words, not $expected"
        val seconds = (System.nanoTime() - began) / 1e9
        if seconds > 5 then println(f"$name took $seconds%.0f s")
      catch
        case e: VariantError => refused += s"$name: ${e.getMessage}"
        case e: Exception    => wrong += s"$name: $e"
    println(s"$programs programs ($bounded with a length bound), $words answers; refused ${refused.result().length}")
    if sys.env.contains("RASPV_RASP_RECORDS") then refused.result().foreach(println)
    else assertEquals(refused.result(), Nil)
    val bad = wrong.result()
    bad.map(_.takeWhile(_ != ':')).distinct.foreach(n => println(bad.find(_.startsWith(n)).get))
    assertEquals(bad.length, 0)
  }

  /** Pairs name.rasp, name.seq; a line of name.seq is a word and the values of the last s-op at all its positions, or
    * ERROR, separated by tabs. RASPV_RASP_SEQUENCES names other pairs. */
  private val sequences = sys.env.get("RASPV_RASP_SEQUENCES").map(Path.of(_)).getOrElse(root.resolve("cli/src/test/resources/variants/sequences"))

  test("the values of the original interpreter at all positions, with look-ahead") {
    var words = 0
    val wrong = List.newBuilder[String]
    val fraction = "(-?[0-9]+)/([0-9]+)".r
    val files = Files.list(sequences).iterator.asScala.toList.sorted.filter(_.toString.endsWith(".rasp"))
    for f <- files do
      try
        val t = RaspRun.parse(Files.readString(f))
        for line <- Files.readAllLines(Path.of(f.toString.stripSuffix("rasp") + "seq")).asScala do
          val row = line.split("\t", -1).toVector
          val w = row.head.map(_.toString)
          val ours = t.run(w)
          val expected = if row.tail == Vector("ERROR") then Vector.fill(w.length)("ERROR") else row.tail
          words += 1
          val same = ours.length == expected.length && ours.zip(expected).forall {
            case (fraction(n, d), y) => y.toDoubleOption.exists(v => math.abs(v - n.toDouble / d.toDouble) < 1e-9)
            case (x, y)              => x == y }
          if !same then wrong += s"${f.getFileName}: $ours on ${row.head}, which has $expected"
      catch case e: Exception => wrong += s"${f.getFileName}: $e"
    println(s"${files.length} programs, $words words with all positions")
    val bad = wrong.result()
    bad.map(_.takeWhile(_ != ':')).distinct.take(40).foreach(n => println(bad.find(_.startsWith(n)).get))
    assertEquals(bad.length, 0)
  }

  private def label(w: String): Char =
    val closers = Map('b' -> 'a', 'd' -> 'c')
    def go(i: Int, stack: List[Char]): Char =
      if i == w.length then (if stack.isEmpty then 'T' else 'P')
      else if !closers.contains(w(i)) then go(i + 1, w(i) :: stack)
      else if stack.headOption.contains(closers(w(i))) then go(i + 1, stack.tail)
      else 'F'
    go(0, Nil)

  private def same(p: Program, n: Int, language: String => Boolean): Unit =
    val run = Interpreter(p)
    val crasp = translated(p)
    for w <- VariantCli.words(p.letters.sorted).takeWhile(_.length <= n) do
      assertEquals(run.accepts(w), language(w.mkString), s"interpreter on ${w.mkString}")
      assertEquals(crasp(w), language(w.mkString), s"C-RASP on ${w.mkString}")

  test("the example programs accept their languages") {
    def equally(w: String) = w.count(_ == 'a') == w.count(_ == 'b')
    val languages = Map[String, String => Boolean](
      "dyck-1" -> (label(_) == 'T'),
      "dyck-1-bug" -> equally,
      "dyck-2" -> (label(_) == 'T'),
      "anbn" -> (w => w.matches("a*b*") && equally(w)),
      "majority" -> (w => w.count(_ == 'b') > w.count(_ == 'a')),
      "tomita-2" -> (_.matches("(ba)+")))
    val files = Files.list(dir).iterator.asScala.map(_.getFileName.toString.stripSuffix(".rasp")).toSet
    assertEquals(files, languages.keySet + "dyck-2-bug")
    for (f, l) <- languages do
      val text = Files.readString(dir.resolve(s"$f.rasp"))
      if f == "dyck-2" then for c <- "TPF" do same(Rasp.parse(text, label = Some(c.toString), maxLength = Some(5)), 5, label(_) == c)
      else same(Rasp.parse(text), 9, l)
  }

  test("the search finds the mistake in dyck-2-bug.rasp") {
    def machine(f: String) =
      val p = Rasp.parse(Files.readString(dir.resolve(f)), label = Some("T"), maxLength = Some(6))
      () => Search.CoreMachine(p, p.letters.toVector, 6)
    def search(f: String) =
      val letters = Vector("a", "b", "c", "d")
      Search.run(machine(f), machine("dyck-2.rasp"), letters, 6, _ != _, true, 60).counts.get.map(_._1).sum
    assertEquals(search("dyck-2.rasp"), 0L)
    assert(search("dyck-2-bug.rasp") > 0)
  }

  test("what cannot be read exactly is refused, and the message names the reason") {
    def refuse(program: String, message: String, label: Option[String] = None, n: Option[Int] = Some(5)) =
      val e = intercept[VariantError](translated(Rasp.parse(program, label = label, maxLength = n)))
      assert(e.getMessage.contains(message), s"$program\ngives: ${e.getMessage}")
    val ab = "# alphabet: a b\n"
    refuse("x = tokens == \"a\";", "alphabet")
    // reverse, sort and a histogram of the whole input, read at positions other than the last
    refuse(ab + "flip = select(indices, length - 1 - indices, ==); r = aggregate(flip, tokens); x = r == shift(r, 1, \"a\");", "length of the input")
    refuse(ab + "less = select(tokens == \"a\", tokens == \"b\", ==); hist = selector_width(less); x = selector_width(select(hist, hist, ==));", "later positions")
    refuse(ab + "before = select(tokens, tokens, <); place = selector_width(before); x = aggregate(select(place, indices, ==), tokens);", "later positions", label = Some("a"))
    // an average or a count as a symbol, without a bound
    val average = ab + "p = select(indices, indices, <=); m = aggregate(p, indicator(tokens == \"a\")); x = has_focus(select(m, m, ==) and select(indices, indices, <));"
    refuse(average, "--max-length", n = None)
    assert(Interpreter(Rasp.parse(average, maxLength = Some(5))).accepts(Seq("a", "a")))
    refuse(ab + "x = tokens;", "--label")
  }

  test("reverse and a histogram are read exactly at the last position") {
    val ab = "# alphabet: a b\n"
    same(Rasp.parse(ab + "x = aggregate(select(indices, length - 1 - indices, ==), tokens);", label = Some("a")), 7, _.head == 'a')
    same(Rasp.parse(ab + "x = selector_width(select(tokens, tokens, ==)) == 2;"), 7, w => w.count(_ == w.last) == 2)
  }

  test("numbers are exact, where the original rounds floats") {
    // The original rejects both words: there 0.1 * 3 is not 0.3, and 22 * (15 / 22) is not 15.
    val ab = "# alphabet: a b\n"
    assert(Interpreter(Rasp.parse(ab + "x = 0.1 * count(tokens, \"a\") == 0.3;")).accepts("aaab".map(_.toString)))
    val n = "(indices + 1) * aggregate(select(indices, indices, <=), indicator(tokens == \"a\"))"
    assert(Interpreter(Rasp.parse(ab + s"x = $n == round($n);")).accepts(List.fill(15)("a") ++ List.fill(7)("b")))
  }
