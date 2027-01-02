package raspv

import scala.util.Random
import raspv.brasp.Brasp
import raspv.brasp.Brasp.{Def, Expr, Position}
import raspv.crasp.*
import raspv.drasp.*

/** The D-RASP interpreter and the B-RASP and C-RASP translations, checked
  * against the in-process B-RASP and C-RASP evaluators. */
class DraspSuite extends munit.FunSuite:
  // The learner tests run the search; under a loaded machine they can take longer than the default 30 s.
  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")
  def words(alphabet: List[String], maxLength: Int, minLength: Int = 0): Iterator[Vector[String]] =
    Iterator.range(minLength, maxLength + 1).flatMap { n =>
      (0 until n).foldLeft(Iterator(Vector.empty[String]))((ws, _) => ws.flatMap(w => alphabet.iterator.map(w :+ _)))
    }

  /** Words on which the D-RASP program disagrees with the reference, with the precision. */
  def mismatches(p: Program, reference: Vector[String] => Boolean, ws: Iterator[Vector[String]],
      precisions: List[Option[Int]]): List[(String, Option[Int])] =
    ws.flatMap { w =>
      val expected = reference(w)
      precisions.filter(q => Interpreter.accepts(p, w, q) != expected).map(q => (w.mkString, q))
    }.take(5).toList

  val BraspPrecisions = List(None, Some(1), Some(2))
  val CraspPrecisions = List(None, Some(0), Some(1))

  def checkBrasp(text: String, maxLength: Int): Program =
    val source = Brasp.parse(text)
    val p = FromBrasp.translate(source, maxLength + 1)
    assertEquals(mismatches(p, w => Brasp.accepts(source, w), words(source.alphabet, maxLength), BraspPrecisions), Nil)
    p

  def checkCrasp(text: String, maxLength: Int): Program =
    val source = Parser.parse(text)
    val p = FromCrasp.translate(source, "Out", maxLength + 1)
    val alphabet = source.alphabet.toList.sorted
    // C-RASP rejects the empty word; so does the translation (every Boolean is 0 at BOS).
    assertEquals(mismatches(p, w => Evaluator(source).accepts(w), words(alphabet, maxLength), CraspPrecisions), Nil)
    p

  test("rationals round down to multiples of 2^-p") {
    assertEquals(Rat(5, 3).floorTo(1), Rat(3, 2))
    assertEquals(Rat(-1, 3).floorTo(1), Rat(-1, 2))
    assertEquals(Rat(-1, 3).floorTo(0), Rat.int(-1))
    assertEquals(Rat(1, 2).floorTo(1), Rat(1, 2))
    assertEquals(Rat(3, 4) + Rat(1, 4), Rat.One)
    assertEquals(Rat.parse("-6/4"), Rat(-3, 2))
    assert(Rat(1, 3) < Rat(1, 2))
  }

  test("B-RASP (ab)+, a language with a bad pair") {
    checkBrasp("""alphabet a b
      |a = symbol a
      |b = symbol b
      |bad = rightmost(true, (a@i & a@j) | (b@i & !a@j))
      |before = rightmost(bad@j, true)
      |out = b & !bad & !before
      |output out""".stripMargin, 8)
  }

  test("B-RASP Sigma* b e*, which no C-RASP program defines") {
    val p = checkBrasp("""alphabet a b e
      |b = symbol b
      |e = symbol e
      |lastb = rightmost(!e@j, b@j)
      |out = (!e & b) | (e & lastb)""".stripMargin, 6)
    assert(Program.usesPos(p))
  }

  test("B-RASP leftmost attention: the first letter equals the last") {
    checkBrasp("""alphabet a b
      |a = symbol a
      |b = symbol b
      |s = bos
      |fa = leftmost(!s@j, a@i & a@j)
      |fb = leftmost(!s@j, b@i & b@j)
      |out = !s & (fa | fb)""".stripMargin, 8)
  }

  test("B-RASP scores that read many letters code the token instead of the bits") {
    // The score reads 40 letter operators at the query and at the key: 2^40 codes
    // per position as bits, 41 as tokens.
    val letters = (('a' to 'z') ++ ('A' to 'N')).map(_.toString).toList
    val same = letters.map(l => s"(q$l@i & q$l@j)").mkString(" | ")
    val text = (s"alphabet ${letters.mkString(" ")}" :: letters.map(l => s"q$l = symbol $l") ++
      List(s"seen = rightmost($same, true)", "last = rightmost(true, seen@j)", "out = seen & !last")).mkString("\n")
    val source = Brasp.parse(text)
    val p = FromBrasp.translate(source, 13)
    val attention = p.ops.collect { case Op.Select(_, _, _, a: Logits.Attention) => a }
    assert(attention.exists(a => a.queryByToken.size == 40 && a.keyByToken.size == 40))
    assert(p.kinds.values.map(_.dim).max <= 41 * 13)
    val rng = Random(7)
    val sample = words(letters, 2) ++ Iterator.fill(300)(Vector.fill(1 + rng.nextInt(12))(letters(rng.nextInt(40))))
    assertEquals(mismatches(p, w => Brasp.accepts(source, w), sample, BraspPrecisions), Nil)
    assertEquals(Codec.read(Codec.write(p)), p)
    // Fewer letter operators than tokens: the bits stay in the code.
    val small = FromBrasp.translate(Brasp.parse("alphabet a b c\na = symbol a\nx = rightmost(a@i & !a@j, true)"), 9)
    assert(small.ops.collect { case Op.Select(_, _, _, a: Logits.Attention) => a }.forall(_.queryByToken.isEmpty))
  }

  test("B-RASP translation needs precision 1: precision 0 loses the chosen key") {
    val source = Brasp.parse("alphabet a b\na = symbol a\nprev = rightmost(true, a@j)\noutput prev")
    val p = FromBrasp.translate(source, 9)
    val wrong = words(source.alphabet, 8).filter(w => Interpreter.accepts(p, w, Some(0)) != Brasp.accepts(source, w))
    assert(wrong.nonEmpty)
  }

  test("C-RASP Dyck-1 needs no positional variable") {
    val p = checkCrasp("""ALPHABET: a b
      |CA = #a
      |CB = #b
      |V = CA < CB
      |Out = (CA = CB) & (#V = 0)""".stripMargin, 9)
    assert(!Program.usesPos(p))
    assertEquals(Program.stats(p).layers, 2)
  }

  test("C-RASP windows, periods, min, max and conditionals") {
    val p = checkCrasp("""ALPHABET: a b
      |IB = b
      |Out = (#<(1,2) a = 2) & %3=1 & (max(#a, 2) < (IB ? #(a | b) : min(9, #b)))""".stripMargin, 9)
    assert(Program.usesPos(p))
    checkCrasp("""ALPHABET: a b
      |W = #<(0,3) a - #<(2) b + #<(1) a
      |Out = W <= #a - #b + 1""".stripMargin, 9)
  }

  test("C-RASP programs that recurse through #< are outside the translation") {
    val source = Parser.parse("ALPHABET: a b\nOut = a | 0 < C\nC = #<(1) Out")
    assert(Evaluator(source).accepts(Vector("b", "a", "b")))
    intercept[Unsupported](FromCrasp.translate(source))
  }

  // -- random programs -------------------------------------------------------------

  def randomBrasp(rng: Random, alphabet: List[String], m: Int): Brasp.Program =
    val base = List(Def.Symbol("isa", "a"), Def.Symbol("isb", "b"), Def.Bos("isbos"))
    val defs = scala.collection.mutable.ArrayBuffer.from(base)
    def names = defs.map(Brasp.nameOf).toVector
    def unary(d: Int): Expr =
      rng.nextInt(if d > 0 then 7 else 3) match
        case 0 => Expr.Const(rng.nextBoolean())
        case 1 | 2 => Expr.Ref(names(rng.nextInt(names.length)), Position.I)
        case 3 | 4 => Expr.Not(unary(d - 1))
        case 5 => Expr.And(List(unary(d - 1), unary(d - 1)))
        case _ => Expr.Or(List(unary(d - 1), unary(d - 1)))
    def binary(d: Int): Expr =
      rng.nextInt(if d > 0 then 8 else 4) match
        case 0 => Expr.Const(true)
        case 1 => Expr.Ref(names(rng.nextInt(names.length)), Position.I)
        case 2 | 3 => Expr.Ref(names(rng.nextInt(names.length)), Position.J)
        case 4 => Expr.Not(binary(d - 1))
        case 5 | 6 => Expr.And(List(binary(d - 1), binary(d - 1)))
        case _ => Expr.Or(List(binary(d - 1), binary(d - 1)))
    for k <- 0 until m do
      val name = s"p$k"
      defs += (rng.nextInt(10) match
        case x if x < 3 => Def.Rightmost(name, binary(2), binary(2))
        case x if x < 6 => Def.Leftmost(name, binary(2), binary(2))
        case _ => Def.Bool(name, unary(2)))
    Brasp.Program(defs.toList, s"p${m - 1}", alphabet)

  def randomCrasp(rng: Random, m: Int): CRASP =
    val bools = scala.collection.mutable.ArrayBuffer.empty[BoolRule]
    val counts = scala.collection.mutable.ArrayBuffer.empty[CountRule]
    def bool(d: Int): BoolExpr =
      rng.nextInt(if d > 0 then 12 else 4) match
        case 0 => BoolAtomInitial(if rng.nextBoolean() then "a" else "b")
        case 1 => val p = 2 + rng.nextInt(2); BoolAtomPositionPeriod(p, rng.nextInt(p))
        case 2 | 3 =>
          if bools.isEmpty then BoolAtomInitial("a") else BoolAtomBoolRule(bools(rng.nextInt(bools.length)).name)
        case 4 | 5 => BoolExprNot(bool(d - 1))
        case 6 => BoolExprAnd(bool(d - 1), bool(d - 1))
        case 7 => BoolExprOr(bool(d - 1), bool(d - 1))
        case 8 | 9 => BoolAtomComparison(rng.nextBoolean(), term(d - 1), term(d - 1))
        case _ => BoolAtomEqual(term(d - 1), term(d - 1))
    def term(d: Int): CountExpr =
      rng.nextInt(if d > 0 then 10 else 5) match
        case 0 => CountAtomConst(rng.nextInt(4).toString)
        case 1 | 2 => CountAtomCounting(bool(d - 1 max 0))
        case 3 =>
          val (s, t) = (rng.nextInt(3), rng.nextInt(4))
          rng.nextInt(3) match
            case 0 => CountAtomCounting(bool(d - 1 max 0), Some(s), None)
            case 1 => CountAtomCounting(bool(d - 1 max 0), None, Some(t))
            case _ => CountAtomCounting(bool(d - 1 max 0), Some(s), Some(t))
        case 4 =>
          if counts.isEmpty then CountAtomConst("1") else CountAtomCountRule(counts(rng.nextInt(counts.length)).name)
        case 5 =>
          if bools.isEmpty then CountExprAdd(term(d - 1), term(d - 1))
          else CountExprConditional(bools(rng.nextInt(bools.length)).name, term(d - 1), term(d - 1))
        case 6 => CountExprAdd(term(d - 1), term(d - 1))
        case 7 => CountExprSubtract(term(d - 1), term(d - 1))
        case 8 => CountExprMin(term(d - 1), term(d - 1))
        case _ => CountExprMax(term(d - 1), term(d - 1))
    for k <- 0 until m do
      if rng.nextBoolean() then counts += CountRule(s"C$k", term(2)) else bools += BoolRule(s"P$k", bool(2))
    bools += BoolRule("Out", bool(2))
    CRASP(Set("a", "b"), bools.toList, counts.toList)

  test("random B-RASP programs agree with the B-RASP evaluator") {
    val rng = Random(2026)
    var nontrivial = 0
    for _ <- 0 until 150 do
      val source = randomBrasp(rng, List("a", "b"), 2 + rng.nextInt(5))
      val p = FromBrasp.translate(source, 8)
      assertEquals(mismatches(p, w => Brasp.accepts(source, w), words(source.alphabet, 7), BraspPrecisions), Nil,
        source.toString)
      val answers = words(source.alphabet, 7).map(w => Brasp.accepts(source, w)).toSet
      if answers.size == 2 then nontrivial += 1
      assertEquals(Codec.read(Codec.write(p)), p)
      Render.program(p)
    assert(nontrivial >= 50, nontrivial)
  }

  test("random C-RASP programs agree with the C-RASP evaluator") {
    val rng = Random(2027)
    var nontrivial = 0
    for _ <- 0 until 150 do
      val source = randomCrasp(rng, 1 + rng.nextInt(4))
      val p = FromCrasp.translate(source, "Out", 8)
      assertEquals(mismatches(p, w => Evaluator(source).accepts(w), words(List("a", "b"), 7), CraspPrecisions), Nil,
        source.toString)
      val answers = words(List("a", "b"), 7, 1).map(w => Evaluator(source).accepts(w)).toSet
      if answers.size == 2 then nontrivial += 1
      assertEquals(Codec.read(Codec.write(p)), p)
      Render.program(p)
    assert(nontrivial >= 50, nontrivial)
  }

  test("translations stay exact on long words") {
    val rng = Random(7)
    for _ <- 0 until 20 do
      val b = randomBrasp(rng, List("a", "b"), 4)
      val c = randomCrasp(rng, 3)
      val (pb, pc) = (FromBrasp.translate(b, 61), FromCrasp.translate(c, "Out", 61))
      for _ <- 0 until 5 do
        val w = Vector.fill(30 + rng.nextInt(31))(if rng.nextBoolean() then "a" else "b")
        for q <- BraspPrecisions do assertEquals(Interpreter.accepts(pb, w, q), Brasp.accepts(b, w))
        for q <- CraspPrecisions do assertEquals(Interpreter.accepts(pc, w, q), Evaluator(c).accepts(w))
  }

  test("B-RASP references are listed in one pass, from left to right with repeats") {
    val e = Expr.And(List(Expr.Ref("a", Position.I),
      Expr.Or(List(Expr.Ref("b", Position.J), Expr.Not(Expr.Ref("a", Position.I)))), Expr.Ref("c", Position.I)))
    assertEquals(Brasp.refs(e).map(r => (r.name, r.position)),
      List(("a", Position.I), ("b", Position.J), ("a", Position.I), ("c", Position.I)))
  }

  test("a deep chain of conjunctions: the interpreter merges it and keeps the scores, with the same answers") {
    // score = (...((x@i & !y@j) & !y@j) ... & !y@j), 30,000 operators deep: the interpreter runs the merged
    // chain and looks scores up by the digits of the codes from the second word on.
    val n = 30000
    val text = s"alphabet a b\nx = symbol a\ny = symbol b\nf = rightmost(${"(" * n}x@i${" & !y@j)" * n}, x@j)\n" +
      "g = (f | y) | f\noutput g\n"
    val source = Brasp.parse(text)
    val p = FromBrasp.translate(source, 9)
    for _ <- 1 to 2 do
      assertEquals(mismatches(p, w => Brasp.accepts(source, w), words(source.alphabet, 6), BraspPrecisions), Nil)
    // The program itself keeps the nested chain.
    assertEquals(Codec.read(Codec.write(p)), p)
    assert(p.evaluated != p.ops)
  }

  // -- D-RASP back to C-RASP -------------------------------------------------------

  /** C-RASP to D-RASP and back at each precision: the result accepts the same words as the source. */
  def roundTrip(source: CRASP, maxLength: Int, precisions: List[Int] = List(0, 1, 2)): List[FromDrasp.Result] =
    val d = FromCrasp.translate(source, "Out", maxLength + 1)
    val alphabet = source.alphabet.toList.sorted
    val reference = Evaluator(source)
    precisions.map { q =>
      val r = FromDrasp.translate(d, q)
      assert(!r.acceptsEmpty)
      val back = Evaluator(r.program)
      val bad = words(alphabet, maxLength, 1).filter(w => back.accepts(w) != reference.accepts(w)).take(3).toList
      assertEquals(bad.map(_.mkString), Nil, s"precision $q\n${r.text}")
      assertEquals(Parser.parse(r.text), r.program)
      r
    }

  test("D-RASP back to C-RASP: Dyck-1, majority and Dyck-2 of depth 2 keep their languages") {
    for text <- List(
        "ALPHABET: a b\nCA = #a\nCB = #b\nV = CA < CB\nOut = (CA = CB) & (#V = 0)",
        "ALPHABET: a b\nPa = a\nPb = b\nOut = Ca <= Cb\nCa = #Pa\nCb = #Pb",
        """ALPHABET: a b
          |Ca = #a
          |Cb = #b
          |Bal = Ca - Cb
          |Neg = (Ca < Cb)
          |TooDeep = (2 < Bal)
          |Viol = Neg | TooDeep
          |Balanced = (Ca = Cb)
          |NoViol = (#Viol = 0)
          |Out = Balanced & NoViol""".stripMargin) do
      roundTrip(Parser.parse(text), 9)
  }

  test("D-RASP back to C-RASP: random C-RASP programs without #< and % keep their languages") {
    val rng = Random(2028)
    var tried = 0
    while tried < 80 do
      val source = randomCrasp(rng, 1 + rng.nextInt(4))
      if !Program.usesPos(FromCrasp.translate(source, "Out", 8)) then
        tried += 1
        roundTrip(source, 7)
  }

  test("D-RASP back to C-RASP: rounded averages read in sums, at several precisions") {
    // x = the rounded share of a among BOS and the letters so far; y = 2x + [b]; Out = y >= 3/2 or the
    // share of y >= 1 is at least 1/2, a program that no C-RASP translation produced.
    val p = Program(List("a", "b"), 12, List(
      Op.ElementWise("isA", List("token"), Output.Numerical(List(Part.Scalar(NExpr.Ind(BExpr.Is("token", 1)))))),
      Op.Aggregate("x", Nil, "isA"),
      Op.ElementWise("y", List("x", "token"), Output.Numerical(List(Part.Scalar(NExpr.Sum(List(
        NExpr.Scale(Rat.int(2), NExpr.Coord("x", 0)), NExpr.Ind(BExpr.Is("token", 2)))))))),
      Op.ElementWise("big", List("y"), Output.Numerical(List(Part.Scalar(NExpr.Ind(
        BExpr.Ge(NExpr.Coord("y", 0), NExpr.Const(Rat.One))))))),
      Op.Aggregate("share", Nil, "big"),
      Op.ElementWise("o", List("y", "share"), Output.Numerical(List(Part.Scalar(NExpr.Ind(BExpr.Or(List(
        BExpr.Ge(NExpr.Coord("y", 0), NExpr.Const(Rat(3, 2))),
        BExpr.Ge(NExpr.Coord("share", 0), NExpr.Const(Rat.Half)))))))))), "o")
    for q <- List(0, 1, 2, 3) do
      val r = FromDrasp.translate(p, q)
      val back = Evaluator(r.program)
      val bad = words(List("a", "b"), 9, 1).filter(w => back.accepts(w) != Interpreter.accepts(p, w, Some(q)))
        .take(3).toList
      assertEquals(bad.map(_.mkString), Nil, s"precision $q\n${r.text}")
      assertEquals(r.acceptsEmpty, Interpreter.accepts(p, Vector.empty, Some(q)))
  }

  // -- decompiled programs: Bilinear selectors and next-symbol outputs ---------------------------------

  /** A decoded program of Huang et al. in benchmarks/drasp/decompiled. */
  def decoded(name: String): Program =
    Codec.read(java.nio.file.Files.readString(java.nio.file.Path.of(s"../benchmarks/drasp/decompiled/$name.json")))

  test("exp is rounded to the given significant digits, the same on every call") {
    assertEquals(Rat.exp(Rat.Zero, 4), Rat.One)
    assertEquals(Rat.exp(Rat.One, 6), Rat(271828, 100000))
    assertEquals(Rat.exp(-Rat.One, 4), Rat(3679, 10000))
    assertEquals(Rat.exp(Rat.parse("-12.3") * Rat(1, 4), 4), Rat(4619, 100000))
    // e^2500 = 5.448... * 10^1085
    val big = Rat.exp(Rat.int(2500), 4)
    assert(big.isInteger && big.num.toString.length == 1086 && big.num.toString.startsWith("5448"), big.num.toString.take(8))
    assertEquals(Rat.exp(Rat.parse("0.7"), 12), Rat.exp(Rat.parse("7/10"), 12))
  }

  test("decoded programs: the JSON reads back to the same program") {
    for name <- List("tomita-2", "abcde-plus", "abd-bc", "tomita-7") do
      val p = decoded(name)
      assertEquals(Codec.read(Codec.write(p)), p, name)
      assert(Render.program(p).contains("logits = "), name)
  }

  test("decoded programs: next-symbol prediction on short words") {
    // Tomita 2 = (10)* with a = 0, b = 1; Tomita 7 = 0*1*0*1*, whose decoded program rejects 1 0^6.
    val t2 = decoded("tomita-2")
    for (w, expected) <- List("" -> true, "ba" -> true, "baba" -> true, "bab" -> false, "ab" -> false, "bb" -> false) do
      assertEquals(Interpreter.accepts(t2, w.map(_.toString).toVector), expected, w)
    val t7 = decoded("tomita-7")
    assert(Interpreter.accepts(t7, "baaaaa".map(_.toString).toVector))
    val run = Interpreter.run(t7, "baaaaaa".map(_.toString).toVector)
    assertEquals(run.firstRejected, Some(6))
    // The logit of a after b a^5 is 2 + (10 - 25)/7 = -1/7, up to the rounding of the weights.
    assert((run.logit(6, 0) + Rat(1, 7)).signum.abs <= 1 && Rat.show(run.logit(6, 0), 4) == "-0.1429",
      Rat.show(run.logit(6, 0), 8))
    intercept[Unsupported](FromDrasp.translateExact(t7))
  }

  test("decoded programs back to C-RASP in exact arithmetic agree with the interpreter") {
    // Words up to length 5 only: the in-process C-RASP evaluator counts in Int, and the weights of
    // {a,b}*d{b,c}* make coefficients near 10^11.
    for (name, maxLength) <- List(("tomita-2", 9), ("abcde-plus", 6)) do
      val p = decoded(name)
      val r = FromDrasp.translateExact(p)
      assertEquals(Parser.parse(r.text), r.program)
      assertEquals(r.acceptsEmpty, Interpreter.accepts(p, Vector.empty))
      val back = Evaluator(r.program)
      val bad = words(p.alphabet, maxLength, 1).filter(w => back.accepts(w) != Interpreter.accepts(p, w)).take(3)
      assertEquals(bad.map(_.mkString).toList, Nil, s"$name\n${r.text}")
  }

  test("a Bilinear selector with a query, back to C-RASP in exact arithmetic") {
    // Weights exp(logit / 2) to 2 digits keep the C-RASP coefficients small for the Int evaluator.
    val json = """{"format": "D-RASP", "version": 1, "alphabet": ["a", "b", "c"], "positions": 1,
      |"next": {"outputs": ["a", "b", "c", "eos"], "end": "eos",
      |  "terms": [{"input": "token", "matrix": [[1, 0, -1, 0], [0, 1, 0, -1], [-1, 0, 1, 1], [0, -1, 1, 0]]},
      |            {"input": "m", "matrix": [[0, 1, 0, -2], [2, -1, 0, 1], [-1, 2, 1, 0], [0, 0, -2, 1]]}],
      |  "bias": [0.5, 0, -0.5, -1]},
      |"ops": [
      |  {"select": "s", "query": "token", "key": "token", "logits": {"bilinear":
      |    {"matrix": [[0, 1, -1, 2], [1, 0, 2, -2], [-1, 2, 0, 1], [2, -1, 1, 0]], "key_bias": [0, 1, 0, -1],
      |     "scale": "1/2", "digits": 2}}},
      |  {"aggregate": "m", "selectors": ["s"], "value": "token"}]}""".stripMargin
    val p = Codec.read(json)
    val r = FromDrasp.translateExact(p)
    val back = Evaluator(r.program)
    val ws = words(p.alphabet, 6, 1).toList
    assert(ws.count(Interpreter.accepts(p, _)) > 0 && ws.count(!Interpreter.accepts(p, _)) > 0)
    val bad = ws.filter(w => back.accepts(w) != Interpreter.accepts(p, w)).take(3)
    assertEquals(bad.map(_.mkString), Nil, r.text)
    assertEquals(r.acceptsEmpty, Interpreter.accepts(p, Vector.empty))
  }

  test("words given as runs are decided at the ends of the runs, as the interpreter decides them") {
    val p = decoded("abd-bc")
    def runs(w: Vector[String]): List[(String, BigInt)] =
      w.foldLeft(List.empty[(String, BigInt)]) {
        case ((x, m) :: rest, y) if x == y => (x, m + 1) :: rest
        case (acc, y)                      => (y, BigInt(1)) :: acc
      }.reverse
    val bad = words(p.alphabet, 6, 1).filter(w => Runs.decide(p, runs(w)).accepts != Interpreter.accepts(p, w)).take(3)
    assertEquals(bad.map(_.mkString).toList, Nil)
    // Many a's outweigh the d: a^27355116 d a is accepted, though not in {a,b}*d{b,c}*.
    assert(!Runs.decide(p, List(("a", BigInt(27355115)), ("d", BigInt(1)), ("a", BigInt(1)))).accepts)
    assert(Runs.decide(p, List(("a", BigInt(27355116)), ("d", BigInt(1)), ("a", BigInt(1)))).accepts)
    assertEquals(Runs.decide(p, List(("a", BigInt(29900000)), ("d", BigInt(1)), ("c", BigInt(1)))).rejectedAt,
      Some((BigInt(29900001), "c")))
    intercept[Unsupported](Runs.decide(decoded("tomita-7"), List(("b", BigInt(1)))))
  }

  test("D-RASP programs that read pos or a selector are outside the translation back to C-RASP") {
    intercept[Unsupported](FromDrasp.translate(FromBrasp.translate(Brasp.parse(
      "alphabet a b\na = symbol a\nf = rightmost(true, a@j)\noutput f\n"), 9), 1))
    intercept[Unsupported](FromDrasp.translate(FromCrasp.translate(Parser.parse(
      "ALPHABET: a b\nOut = %2=1 & a"), "Out", 9), 0))
  }

  /** Runs a node of the Lustre encoding of D-RASP (integer and Boolean streams, ->, pre, if, arithmetic),
    * one letter code per step; step returns the output after the letters so far. */
  final class LustreRun(node: raspv.lustre.Node):
    import raspv.lustre.{BinaryOp, BinaryOperator as LOp, BoolLiteral, Expr, IfThenElse, IntLiteral, Not, Pre,
      Variable}
    private val rhs = node.equations.map(e => e.lhs -> e.rhs).toMap
    private val past = scala.collection.mutable.ArrayBuffer.empty[scala.collection.mutable.HashMap[String, Any]]
    private def value(n: String, at: Int): Any =
      past(at).get(n) match
        case Some(v) => v
        case None =>
          val v = eval(rhs(n), at)
          past(at)(n) = v
          v
    private def int(e: Expr, at: Int): BigInt = eval(e, at).asInstanceOf[BigInt]
    private def bool(e: Expr, at: Int): Boolean = eval(e, at).asInstanceOf[Boolean]
    private def eval(e: Expr, at: Int): Any = e match
      case Variable(n)         => value(n, at)
      case IntLiteral(v)       => BigInt(v)
      case BoolLiteral(b)      => b
      case Pre(x)              => eval(x, at - 1)
      case Not(x)              => !bool(x, at)
      case IfThenElse(c, a, b) => if bool(c, at) then eval(a, at) else eval(b, at)
      case BinaryOp(op, a, b) => op match
        case LOp.Arrow => if at == 0 then eval(a, at) else eval(b, at)
        case LOp.And   => bool(a, at) && bool(b, at)
        case LOp.Or    => bool(a, at) || bool(b, at)
        case LOp.Add   => int(a, at) + int(b, at)
        case LOp.Sub   => int(a, at) - int(b, at)
        case LOp.Mul   => int(a, at) * int(b, at)
        case LOp.Mod   => int(a, at).mod(int(b, at))
        case LOp.Eq    => eval(a, at) == eval(b, at)
        case LOp.Neq   => eval(a, at) != eval(b, at)
        case LOp.Lt    => int(a, at) < int(b, at)
        case LOp.Le    => int(a, at) <= int(b, at)
        case LOp.Gt    => int(a, at) > int(b, at)
        case LOp.Ge    => int(a, at) >= int(b, at)
        case other     => throw IllegalArgumentException(other.text)
      case other => throw IllegalArgumentException(other.toString)
    def step(code: Int): Boolean =
      past += scala.collection.mutable.HashMap[String, Any](node.inputs.head.name -> BigInt(code))
      outputs.head
    /** All outputs after the letters so far. */
    def outputs: List[Boolean] = node.outputs.map(o => value(o.name, past.length - 1).asInstanceOf[Boolean])

  /** The words up to maxLength on which the Lustre node and the interpreter disagree. */
  def lustreMismatches(p: Program, maxLength: Int): List[String] =
    val codes = p.alphabet.zipWithIndex.toMap
    val node = DraspLustre.translate(p, "MAIN", "IN", "Out", codes).node
    words(p.alphabet, maxLength, 1).filter { w =>
      val run = LustreRun(node)
      w.map(a => run.step(codes(a))).last != Interpreter.accepts(p, w)
    }.map(_.mkString).take(3).toList

  // -- a symbol at every position ------------------------------------------------------------------------------

  /** The words on which the Lustre node of a program with a symbol output and the interpreter disagree at the end. */
  def symbolMismatches(p: Program, ws: Iterator[Vector[String]]): List[String] =
    val codes = p.alphabet.zipWithIndex.toMap
    val s = p.symbols.get.outputs
    val node = DraspLustre.translateSymbols(p, "MAIN", "IN", s.indices.toList.map(k => s"o$k"), codes).node
    ws.filter { w =>
      val run = LustreRun(node)
      w.foreach(a => run.step(codes(a)))
      s.zip(run.outputs).filter(_._2).map(_._1) != Interpreter.run(p, w).symbol(w.length).toList
    }.map(_.mkString).take(3).toList

  /** A symbol output that projects variables of the program with small random matrices, so that ties occur. */
  def randomReadout(rng: Random, p: Program, outputs: List[String]): Program =
    val kinds = p.kinds
    val variables = Program.Token :: p.ops.collect { case op: (Op.ElementWise | Op.Aggregate) => Program.nameOf(op) }
      .filter(kinds(_).dim < 20)
    def entry() = Rat(rng.nextInt(7) - 3, 1 + rng.nextInt(2))
    val terms = List.fill(1 + rng.nextInt(3))(variables(rng.nextInt(variables.length))).distinct.map(v =>
      Projection(v, Vector.fill(kinds(v).dim)(Vector.fill(outputs.length)(entry()))))
    p.copy(output = "", symbols = Some(SymbolOutput(outputs, terms, Vector.fill(outputs.length)(entry()))))

  def sameSize(p: Program, n: Int): Program = if p.positions > n then p else Program.withPositions(p, n + 1)

  test("symbol outputs in Lustre: random programs with random readouts give the symbols of the interpreter") {
    val rng = Random(2040)
    var (ties, several) = (0, 0)
    for i <- 0 until 120 do
      val p = randomReadout(rng, FromCrasp.translate(randomCrasp(rng, 1 + rng.nextInt(4)), "Out", 8), List("x", "y", "z"))
      assertEquals(Codec.read(Codec.write(p)), p)
      assertEquals(symbolMismatches(p, words(p.alphabet, 6, 1)), Nil, Render.program(p))
      val seen = words(p.alphabet, 6, 1).map(w => Interpreter.run(p, w).symbol(w.length)).toSet
      if seen.contains(None) then ties += 1
      if seen.flatten.size > 1 then several += 1
    assert(ties >= 15 && several >= 40, (ties, several))
  }

  test("symbol outputs in Lustre: averages with selector weights, whose denominators differ") {
    val base = """{"format": "D-RASP", "version": 1, "alphabet": ["a", "b"], "positions": 1,
      |"symbols": {"outputs": ["x", "y", "z"], "bias": ["1/7", 0, "1/5"], "terms": [
      |  {"input": "m", "matrix": [[0, 1, 0], [2, -1, 0], [-1, 2, 1]]}, {"input": "n", "matrix": [[1, 0, 0], [0, 1, 1], [1, 0, 2]]}]},
      |"ops": [
      |  {"select": "s", "query": "token", "key": "token", "logits": {"bilinear": {"matrix": [[0, 1, -1], [1, 0, 2], [-1, 2, 0]],
      |    "scale": "1/2", "digits": 2}}},
      |  {"aggregate": "m", "selectors": ["s"], "value": "token"}, {"aggregate": "n", "selectors": [], "value": "token"}]}""".stripMargin
    val p = Codec.read(base)
    assertEquals(symbolMismatches(p, words(p.alphabet, 8, 1)), Nil)
    assert(DraspLustre.translateSymbols(p, "MAIN", "IN", List("a", "b", "c"), Map("a" -> 0, "b" -> 1)).nonlinear)
  }

  def withRules(rng: Random, p: CRASP): CRASP =
    def pick(): BoolExpr =
      val r = BoolAtomBoolRule(p.boolRules(rng.nextInt(p.boolRules.length)).name)
      rng.nextInt(3) match
        case 0 => r
        case 1 => BoolExprNot(r)
        case _ => BoolExprAnd(r, BoolAtomInitial(if rng.nextBoolean() then "a" else "b"))
    p.copy(boolRules = p.boolRules ++ List("Out_a", "Out_b", "Out_end").map(BoolRule(_, pick())) ++
      List("Check", "Valid").filter(_ => rng.nextInt(3) > 0).map(n => BoolRule(n, BoolExprOr(pick(), pick()))))

  /** The first difference that running both programs finds is as short as that of the Lustre product. */
  def productAgrees(p: Sequence, r: Sequence, generates: Boolean, maxLength: Int, clue: => String): Boolean =
    val codes = ToLustre.alphabetMap(p.alphabet)
    val letters = p.alphabet.toVector.sorted
    val product = Sequence.product(p, r, generates, codes)
    val system = raspv.lustre.Horn(product, Properties.CompareNode, letters.map(codes))
    val mine = Sequence.search(p, r, generates, Some(maxLength), 0).difference
    val theirs = system.shortestViolation(maxLength = maxLength).map(_.map(letters).toVector)
    assertEquals(theirs.map(_.length), mine.map(_.word.length), clue)
    for w <- theirs do assert(Sequence.difference(p, r, generates, w).isDefined, clue)
    // Every word, not only the shortest: the differences that the definition gives start with that one.
    val all = words(letters.toList, maxLength, 1).find(w => Sequence.difference(p, r, generates, w).isDefined)
    assertEquals(all.map(_.length), mine.map(_.word.length), clue)
    mine.isDefined

  test("outputs and generates: the Lustre product has the differences that running both programs finds, C-RASP references") {
    val rng = Random(2041)
    var (differ, same) = (0, 0)
    for i <- 0 until 80 do
      val List(x, y) = List.fill(2)(withRules(rng, randomCrasp(rng, 1 + rng.nextInt(3)))): @unchecked
      val ref = Sequence.Crasp(x)
      // ToLustre has no windows that start at the current position or end before they start, and reads an end 0 as the
      // start; the parser does not produce an end without a start.
      if !List("Some(0)", "None,Some(").exists(x.toString.contains) &&
          scala.util.Try(ref.encode("IN", ToLustre.alphabetMap(ref.alphabet), "r_")).isSuccess then
        val own = Sequence.Drasp(ref.translate(10), sameSize)
        val other = Sequence.Drasp(Sequence.Crasp(y).translate(10), sameSize)
        for generates <- List(false, true); p <- List(own, other) do
          if productAgrees(p, ref, generates, 5, s"$i $generates\n$x\n$y") then differ += 1 else same += 1
        productAgrees(own, other, false, 5, s"$i D-RASP\n$x\n$y")
    assert(differ >= 30 && same >= 30, (differ, same))
  }

  test("outputs and generates: B-RASP references by their circuits") {
    val rng = Random(2042)
    var (differ, same) = (0, 0)
    for i <- 0 until 6 do
      def rules(): String =
        val p = randomBrasp(rng, List("a", "b"), 2 + rng.nextInt(4))
        val names = p.defs.map(Brasp.nameOf)
        val extra = List("Out_a", "Out_b", "Check").map(n => Def.Bool(n, Expr.Ref(names(rng.nextInt(names.length)), Position.I)))
        render(p.copy(defs = p.defs ++ extra, output = "Out_a"))
      val (x, y) = (rules(), rules())
      val ref = Sequence.BraspRules(x)
      for generates <- List(false, true); p <- List(ref, Sequence.BraspRules(y)) do
        if productAgrees(Sequence.Drasp(p.translate(10), sameSize), ref, generates, 5, s"$i\n$x\n$y") then differ += 1 else same += 1
    assert(differ >= 4 && same >= 4, (differ, same))
  }

  def sequenceFile(name: String): java.nio.file.Path = Cli.Root.resolve("benchmarks/drasp/sequences").resolve(name)
  val SequencePairs = List(("generates", "majority-huang.json", "majority.crasp", 7), ("generates", "most-frequent-huang.json", "most-frequent.crasp", 2),
    ("outputs", "most-frequent-so-far.json", "most-frequent-so-far.crasp", 7), ("outputs", "most-frequent-so-far-2.json", "most-frequent-so-far.json", 7),
    ("outputs", "dyck-labels.json", "dyck-labels.crasp", 8), ("outputs", "dyck-labels-2.json", "dyck-labels.json", 8),
    ("outputs", "position-parity.json", "position-parity.crasp", 6), ("outputs", "position-parity-2.json", "position-parity.json", 6),
    ("outputs", "last-of-kind.json", "last-of-kind.brasp", 6), ("outputs", "last-of-kind-2.json", "last-of-kind.brasp", 6),
    ("outputs", "last-of-kind-2.json", "last-of-kind.json", 6),
    ("generates", "sort-2.json", "sort-2.crasp", 8), ("generates", "sort-3.json", "sort-3.crasp", 7), ("generates", "sort-4.json", "sort-4.crasp", 6),
    ("generates", "count-5.json", "count-5.crasp", 20), ("generates", "count-8.json", "count-8.crasp", 20),
    ("generates", "unique-reverse-4.json", "unique-reverse-4.crasp", 20))

  /** The program with one error: two outputs swapped, an output that gets no weight, or every comparison negated. */
  def damaged(p: Program, kind: Int): Program =
    val s = p.symbols.get
    kind match
      case 0 => p.copy(symbols = Some(s.copy(outputs = s.outputs(1) :: s.outputs.head :: s.outputs.drop(2))))
      case 1 => p.copy(symbols = Some(s.copy(terms = s.terms.map(t => t.copy(matrix = t.matrix.map(_.updated(0, Rat.Zero)))), bias = s.bias.updated(0, Rat.Zero))))
      case _ => mapped(p) { case b: BExpr.Ge => BExpr.Not(b); case b => b }

  test("the example programs give the outputs of their references on short words, and planted errors are found") {
    val kept = scala.collection.mutable.ListBuffer.empty[String]
    for (relation, program, reference, n) <- SequencePairs do
      val p = Codec.read(java.nio.file.Files.readString(sequenceFile(program)))
      val ref = Sequence.read(sequenceFile(reference).toString, sameSize)
      val generates = relation == "generates"
      def found(q: Program) = Sequence.search(Sequence.Drasp(q, sameSize), ref, generates, Some(n), 0)
      assertEquals(found(p).difference, None, s"$program $reference")
      assert(found(p).checked > 0, program)
      assertEquals(symbolMismatches(p, words(p.alphabet, if p.alphabet.length > 5 then 2 else 4, 1)), Nil, program)
      for kind <- 0 to 2 if damaged(p, kind) != p do
        val d = found(damaged(p, kind)).difference
        if d.isEmpty then kept += s"$program $kind" else assert(Sequence.difference(Sequence.Drasp(damaged(p, kind), sameSize), ref, generates, d.get.word).isDefined)
    assertEquals(kept.toList, Nil)
  }

  test("drasp verify: outputs and generates without a solver, and what they reject") {
    def check(relation: String, program: String, reference: String, maxLength: Option[Int], search: Boolean = true): (Int, String) =
      val bytes = java.io.ByteArrayOutputStream()
      val out = java.io.PrintStream(bytes)
      val v = Cli.draspVerifySequence(relation, sequenceFile(program).toString, sequenceFile(reference).toString, 10, None, None,
        Cli.DraspSolvers("search", search = search), maxLength, Cli.Out(out, out))
      (v.code, bytes.toString)
    val (c1, t1) = check("generates", "count-5.json", "count-5.crasp", None)
    assert(c1 == 0 && t1.contains("all words on which an output is checked"), t1)
    val (c2, t2) = check("generates", "sort-2.json", "sort-2.crasp", Some(5))
    assert(c2 == 3 && t2.contains("BOUNDED") && t2.contains("not a proof"), t2)
    val (c3, t3) = check("generates", "dyck-labels.json", "dyck-labels.json", None)
    assert(c3 == 1 && t3.contains("a rule Check"), t3)
    val (c4, t4) = check("outputs", "dyck-labels.json", "sort-2.crasp", None)
    assert(c4 == 1 && t4.contains("the alphabets differ"), t4)
    intercept[DraspError](Interpreter.accepts(Codec.read(java.nio.file.Files.readString(sequenceFile("dyck-labels.json"))), Vector("l")))
    intercept[DraspLustre.Unsupported](DraspLustre.translate(Codec.read(java.nio.file.Files.readString(sequenceFile("dyck-labels.json"))),
      "MAIN", "IN", "Out", Map("l" -> 0, "r" -> 1)))
  }

  test("a program that reads its own output: sort, count and reverse, and a tie stops it") {
    def run(name: String, word: String) =
      Sequence.generate(Codec.read(java.nio.file.Files.readString(sequenceFile(name))), word.split(" ").toVector, 100, sameSize)
    assertEquals(run("sort-3.json", "c a b a c sep")._1.mkString(" "), "a a b c c eos")
    assertEquals(run("count-8.json", "n2 n5 sep")._1.mkString(" "), "n2 n3 n4 n5 eos")
    assertEquals(run("unique-reverse-4.json", "c a b sep")._1.mkString(" "), "b a c eos")
    assert(run("most-frequent-so-far.json", "a b") == (Nil, "stopped: no single symbol has the largest logit"))
  }

  test("D-RASP in Lustre: random C-RASP translations, with #< and %, accept as the interpreter does") {
    val rng = Random(2028)
    var nontrivial = 0
    for _ <- 0 until 120 do
      val source = randomCrasp(rng, 1 + rng.nextInt(4))
      val p = FromCrasp.translate(source, "Out", 8)
      assertEquals(lustreMismatches(p, 6), Nil, source.toString)
      assert(!DraspLustre.translate(p, "MAIN", "IN", "Out", p.alphabet.zipWithIndex.toMap).nonlinear)
      if words(p.alphabet, 6, 1).map(Interpreter.accepts(p, _)).toSet.size == 2 then nontrivial += 1
    assert(nontrivial >= 40, nontrivial)
  }

  test("D-RASP in Lustre: decompiled programs and a Bilinear selector with a query, read as next symbols") {
    for name <- List("tomita-2", "abcde-plus", "abd-bc") do assertEquals(lustreMismatches(decoded(name), 7), Nil, name)
    val json = """{"format": "D-RASP", "version": 1, "alphabet": ["a", "b", "c"], "positions": 1,
      |"next": {"outputs": ["a", "b", "c", "eos"], "end": "eos",
      |  "terms": [{"input": "token", "matrix": [[1, 0, -1, 0], [0, 1, 0, -1], [-1, 0, 1, 1], [0, -1, 1, 0]]},
      |            {"input": "m", "matrix": [[0, 1, 0, -2], [2, -1, 0, 1], [-1, 2, 1, 0], [0, 0, -2, 1]]}],
      |  "bias": [0.5, 0, -0.5, -1]},
      |"ops": [
      |  {"select": "s", "query": "token", "key": "token", "logits": {"bilinear":
      |    {"matrix": [[0, 1, -1, 2], [1, 0, 2, -2], [-1, 2, 0, 1], [2, -1, 1, 0]], "key_bias": [0, 1, 0, -1],
      |     "scale": "1/2", "digits": 2}}},
      |  {"aggregate": "m", "selectors": ["s"], "value": "token"}]}""".stripMargin
    val p = Codec.read(json)
    val ws = words(p.alphabet, 6, 1).toList
    assert(ws.count(Interpreter.accepts(p, _)) > 0 && ws.count(!Interpreter.accepts(p, _)) > 0)
    assertEquals(lustreMismatches(p, 6), Nil)
    assertEquals(DraspLustre.translate(p, "MAIN", "IN", "Out", p.alphabet.zipWithIndex.toMap).queryValues, 4)
  }

  test("D-RASP in Lustre: programs of the learner over one, two and three letters accept as the interpreter does") {
    val rng = Random(31)
    val nontrivial = scala.collection.mutable.Map.empty[Int, Int].withDefaultValue(0)
    for letters <- List(List("a"), List("a", "b"), List("a", "b", "c")); i <- 0 until 60 do
      // A short search on random labels gives programs with many different heads and features.
      val samples = List.fill(14)(Vector.fill(1 + rng.nextInt(7))(letters(rng.nextInt(letters.length)))).distinct
        .map(w => (w: IndexedSeq[String], rng.nextBoolean()))
      val r = Learn.learn(Learn.Data(letters, samples), Learn.Config(iters = 150, restarts = 1, seed = i, positions = 14))
      val p = Learn.program(letters, r.params, 12)
      val longest = if letters.length == 1 then 12 else if letters.length == 2 then 7 else 5
      assertEquals(lustreMismatches(p, longest), Nil, s"${letters.length} letters, seed $i\n${Render.program(p)}")
      if words(letters, longest, 1).map(Interpreter.accepts(p, _)).toSet.size == 2 then nontrivial(letters.length) += 1
    assert(List(1, 2, 3).forall(nontrivial(_) >= 10), nontrivial)
  }

  /** drasp verify of a program against a reference file: the output and the verdict. */
  private val kind2 = sys.env.getOrElse("KIND2_BIN",
    java.nio.file.Path.of("../kind2/bin/kind2").toAbsolutePath.normalize.toString)

  // The paths are relative to cli/, not to Cli.Root, which CliSuite sets for its own tests in the same JVM.
  def verified(relation: String, p: Program, reference: java.nio.file.Path,
      solvers: Cli.DraspSolvers = Cli.DraspSolvers()): (String, Cli.Verdict) =
    val err = java.io.ByteArrayOutputStream()
    val quiet = java.io.PrintStream(java.io.ByteArrayOutputStream(), true)
    val v = Cli.draspVerifyProgram(relation, p, Cli.DraspReference.read(reference.toString), 120, Some(kind2), None,
      Cli.Out(quiet, java.io.PrintStream(err, true)), solvers)
    (err.toString, v)

  def referenceFile(name: String, asDrasp: Boolean): java.nio.file.Path =
    val source = java.nio.file.Path.of(s"../benchmarks/learning/reference/classic/$name.crasp")
    if !asDrasp then source
    else
      val f = java.nio.file.Files.createTempFile(name, ".json")
      f.toFile.deleteOnExit()
      java.nio.file.Files.writeString(f, Codec.write(FromCrasp.translate(Parser.parseFile(source), "Out", 9)))

  test("drasp verify: C-RASP and D-RASP references give the same verdicts and confirmed counterexamples") {
    assume(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(kind2)), "Kind2 is not installed")
    def program(name: String) = Codec.read(java.nio.file.Files.readString(referenceFile(name, true)))
    // tomita-1 is b*, a-star-b-star is a*b*: the first is a proper subset of the second.
    val (small, large) = (program("tomita-1"), program("a-star-b-star"))
    val learned = Codec.read(java.nio.file.Files.readString(java.nio.file.Path.of(
      "../benchmarks/learning/results/synth-drasp-20261228/programs/a-before-b.drasp.s1.json")))
    for asDrasp <- List(false, true) do
      val (one, two) = (referenceFile("tomita-1", asDrasp), referenceFile("a-star-b-star", asDrasp))
      assertEquals(verified("equivalent", learned, referenceFile("a-before-b", asDrasp))._2.code, 0)
      assertEquals(verified("subset", small, two)._2.code, 0)
      assertEquals(verified("equivalent", small, one)._2.code, 0)
      for (relation, p, ref, q) <- List(("subset", large, one, small), ("equivalent", large, one, small),
          ("disjoint", small, two, large)) do
        val (err, v) = verified(relation, p, ref)
        assertEquals(v.code, 2, s"$relation, D-RASP reference: $asDrasp\n$err")
        val w = v.witness.get.toVector
        val (inP, inRef) = (Interpreter.accepts(p.copy(positions = w.length + 1), w),
          Interpreter.accepts(q.copy(positions = w.length + 1), w))
        assert(if relation == "disjoint" then inP && inRef else inP != inRef, s"$relation $w")
        if relation == "subset" then assert(inP)
        assert(err.contains(s"interpreter ${if inP then "accepts" else "rejects"} and the reference " +
          s"${if inRef then "accepts" else "rejects"}"), err)
    // Counterexamples longer than the reference has positions: a program with 9 positions still judges them.
    assert(Cli.DraspReference.Drasp(small).accepts(List.fill(40)("b")))
    assert(!Cli.DraspReference.Drasp(small).accepts(List.fill(40)("b") :+ "a"))
  }

  test("drasp verify: the Horn-clause routes prove, refute with confirmed words, and check both other relations") {
    val local = java.nio.file.Path.of("../eldarica/eld").toAbsolutePath.normalize
    val eldarica = sys.env.get("ELDARICA_BIN").orElse(Option.when(java.nio.file.Files.isRegularFile(local))(local.toString))
      .flatMap(raspv.util.Proc.which(_))
    val z3 = raspv.util.Proc.which(sys.env.getOrElse("Z3_BIN", "z3"))
    val routes = List("z3" -> z3.isDefined, "eldarica" -> eldarica.isDefined, "chc" -> (z3.isDefined && eldarica.isDefined),
      "kind2-ts" -> java.nio.file.Files.isRegularFile(java.nio.file.Path.of(kind2))).filter(_._2).map(_._1)
    assume(routes.nonEmpty, "no solver is installed")
    def program(name: String) = Codec.read(java.nio.file.Files.readString(referenceFile(name, true)))
    val (small, large) = (program("tomita-1"), program("a-star-b-star"))
    val learned = Codec.read(java.nio.file.Files.readString(java.nio.file.Path.of(
      "../benchmarks/learning/results/synth-drasp-20261228/programs/a-before-b.drasp.s1.json")))
    for route <- routes; asDrasp <- List(false, true) do
      def check(relation: String, p: Program, name: String, search: Boolean = false) = verified(relation, p,
        referenceFile(name, asDrasp), Cli.DraspSolvers(route, eldarica, z3, search = search))
      assertEquals(check("equivalent", small, "tomita-1")._2.code, 0, route)
      // The learner's programs multiply counts, which Eldarica does not decide here.
      if route != "eldarica" then assertEquals(check("equivalent", learned, "a-before-b")._2.code, 0, route)
      assertEquals(check("subset", small, "a-star-b-star")._2.code, 0, route)
      // Without the search for short words the solver itself refutes; the word is confirmed by the interpreters.
      for search <- List(false, true) do
        val (err, v) = check("equivalent", large, "tomita-1", search)
        assertEquals((v.code, v.witness), (2, Some(List("a"))), s"$route\n$err")
        assertEquals(err.contains("solver: search"), search, err)
      assertEquals(check("subset", large, "tomita-1")._2.witness, Some(List("a")), route)
      assertEquals(check("disjoint", small, "a-star-b-star")._2.witness, Some(List("b")), route)
  }

  test("drasp verify: empty and universal, on every route, agree with disjoint and equivalent against all words") {
    import java.nio.file.{Files, Path}
    val local = Path.of("../eldarica/eld").toAbsolutePath.normalize
    val eldarica = sys.env.get("ELDARICA_BIN").orElse(Option.when(Files.isRegularFile(local))(local.toString))
      .flatMap(raspv.util.Proc.which(_))
    val z3 = raspv.util.Proc.which(sys.env.getOrElse("Z3_BIN", "z3"))
    val hasKind2 = Files.isRegularFile(Path.of(kind2))
    val routes = List("kind2" -> hasKind2, "kind2-ts" -> hasKind2, "z3" -> z3.isDefined, "eldarica" -> eldarica.isDefined,
      "chc" -> (z3.isDefined && eldarica.isDefined)).filter(_._2).map(_._1)
    assume(routes.length >= 2, "fewer than two routes are installed")
    def program(rules: String) = FromCrasp.translate(Parser.parse(s"ALPHABET: a b\n\n$rules\n"), "Out", 9)
    // Counting, so that neither is settled by constant folding: more a than letters; at most as many a as letters.
    val none = program("Out = (#(a | b) + 1 <= #a)")
    val every = program("Out = (#a <= #(a | b))")
    val some = Codec.read(Files.readString(referenceFile("tomita-1", true))) // b*
    val everyFile = Files.createTempFile("every", ".json")
    everyFile.toFile.deleteOnExit()
    Files.writeString(everyFile, Codec.write(every))
    // The expected answers, on short words.
    for (p, accepted) <- List((none, Set(false)), (every, Set(true)), (some, Set(false, true))) do
      assertEquals(words(p.alphabet, 6, 1).map(Interpreter.accepts(p, _)).toSet, accepted)
    for route <- routes; search <- if route == "kind2" then List(false) else List(false, true) do
      val solvers = Cli.DraspSolvers(route, eldarica, z3, search = search)
      def alone(relation: String, p: Program): (String, Cli.Verdict) =
        val err = java.io.ByteArrayOutputStream()
        val quiet = java.io.PrintStream(java.io.ByteArrayOutputStream(), true)
        val v = Cli.draspVerifyProgram(relation, p, Cli.DraspReference.All(p.alphabet.toSet), 60, Some(kind2), None,
          Cli.Out(quiet, java.io.PrintStream(err, true)), solvers)
        (err.toString, v)
      for (p, isNone, isEvery) <- List((none, true, false), (every, false, true), (some, false, false));
          (relation, holds, against) <- List(("empty", isNone, "disjoint"), ("universal", isEvery, "equivalent")) do
        val (err, v) = alone(relation, p)
        assertEquals(v.code, if holds then 0 else 2, s"$route $relation\n$err")
        // empty is refuted by an accepted word and universal by a rejected one.
        if !holds then
          assertEquals(Interpreter.accepts(p, v.witness.get.toVector), relation == "empty", s"$route $relation")
          assert(err.contains(s"the D-RASP interpreter ${if relation == "empty" then "accepts" else "rejects"}\n"), err)
          assert(!err.contains("and the reference"), err)
        assertEquals(verified(against, p, everyFile, solvers)._2.code, v.code, s"$route $relation against all words")
  }

  test("drasp synthesize: --search and --fallback decide what Kind2 leaves undecided; without them the log is unchanged") {
    import java.nio.file.{Files, Path}
    val z3 = raspv.util.Proc.which(sys.env.getOrElse("Z3_BIN", "z3"))
    assume(z3.isDefined, "Z3 is not installed")
    val dir = Files.createTempDirectory("raspv-synth-test")
    // A Kind2 that never decides and counts its calls.
    val calls = dir.resolve("calls")
    val undecided = dir.resolve("kind2")
    Files.writeString(undecided, s"#!/bin/sh\ncat > /dev/null\necho x >> $calls\n" +
      "echo '<Results><Property name=\"P\"><Answer>unknown</Answer></Property></Results>'\n")
    undecided.toFile.setExecutable(true)
    // The reference is b*. The first samples also fit other languages, so that a counterexample is needed.
    val reference = referenceFile("tomita-1", true).toString
    def run(samples: String, fallback: List[String], search: Boolean, rounds: Int = 15, steps: Int = 100000): (Int, List[String], Int) =
      val data = Files.writeString(dir.resolve("train.csv"), samples)
      val log = dir.resolve("log.jsonl")
      Files.deleteIfExists(calls)
      val code = Console.withOut(java.io.ByteArrayOutputStream()) {
        Cli.draspSynthesize(data.toString, "a,b", reference, dir.resolve("o.json").toString, rounds, Some(log.toString), 30, 0,
          Some(undecided.toString), Learn.Config(iters = 1500, restarts = 1, seed = 1), fallback, search, None, z3, steps)
      }
      (code, Files.readAllLines(log).toArray.toList.map(_.toString),
        if Files.exists(calls) then Files.readAllLines(calls).size else 0)
    val all = "+,b\n+,bb\n+,bbb\n-,a\n-,ab\n-,ba\n-,bab\n-,abb\n-,bba\n"
    val (plain, plainLog, _) = run(all, Nil, false)
    assertEquals((plain, plainLog.length), (3, 1))
    assert(!plainLog.head.contains("verify_route") && plainLog.head.contains("UNKNOWN"), plainLog.head)
    val (proved, provedLog, _) = run(all, List("z3"), false)
    assertEquals(proved, 0, provedLog.mkString("\n"))
    assert(provedLog.last.contains("\"verify_route\": \"z3\""), provedLog.last)
    // No sample is negative: the first program accepts everything and the search refutes it before Kind2 runs.
    val (found, foundLog, kind2Calls) = run("+,b\n+,bb\n", List("z3"), true)
    assertEquals(found, 0, foundLog.mkString("\n"))
    val refuted = foundLog.filter(_.contains("REFUTED"))
    assert(refuted.nonEmpty && refuted.forall(l => l.contains("\"verify_route\": \"search\"") &&
      l.contains("\"counterexample\"") && l.contains("\"label\": \"-\"")), foundLog.mkString("\n"))
    assertEquals(kind2Calls, foundLog.length - refuted.length)
    // A last candidate that the search refutes makes the run REFUTED; without the search Kind2 leaves it undecided.
    assertEquals(run("+,b\n+,bb\n", Nil, true, rounds = 1)._1, 2)
    assertEquals(run("+,b\n+,bb\n", Nil, false, rounds = 1)._1, 3)
    // The budget is a number of letters read, so a second run finds the same words.
    def untimed(log: List[String]) = log.map(_.replaceAll("\"[a-z]+_seconds\": [0-9.]+", ""))
    assertEquals(untimed(run("+,b\n+,bb\n", List("z3"), true)._2), untimed(foundLog))
    // The first program for all samples is wrong only on longer words, such as aaaaaa; five letters do not reach them.
    assertEquals(run(all, Nil, true, rounds = 1)._1, 2)
    val (few, _, asked) = run(all, Nil, true, rounds = 1, steps = 5)
    assertEquals((few, asked), (3, 1))
    // The search alone never proves: Kind2 is asked, and its UNKNOWN stands.
    assertEquals(run(all, Nil, true)._1, 3)
    intercept[IllegalArgumentException](run(all, List("kind3"), false))
  }

  /** The transition system of drasp verify for the two programs and the relation. */
  def horn(relation: String, p: Program, ref: Cli.DraspReference): raspv.lustre.Horn =
    val m = ToLustre.alphabetMap(ref.alphabet ++ Set(Properties.EndOfStream, Properties.Eternity))
    val product = Cli.draspProduct(relation, ref.nodes(m),
      DraspLustre.translate(p, Properties.MainFun, Properties.InVar, "Out", m).node, m, ref.alphabet)
    raspv.lustre.Horn(product, Properties.CompareNode, ref.alphabet.toVector.sorted.map(m))

  /** Words on which the transition system and the two interpreters disagree about the relation. */
  def hornMismatches(p: Program, ref: Cli.DraspReference, longest: Int, rng: Random): List[(String, String)] =
    val alphabet = p.alphabet.sorted
    val exhaustive = (0 until longest).foldLeft(Iterator(Vector.empty[Int]))((ws, _) =>
      ws.flatMap(w => alphabet.indices.iterator.map(w :+ _)))
    val random = Iterator.fill(6)(Vector.fill(25)(rng.nextInt(alphabet.length)))
    val wide = if p.positions >= 30 then p else Program.withPositions(p, 30)
    val relations = List("equivalent", "subset", "disjoint").map(r => r -> horn(r, p, ref))
    val answers = scala.collection.mutable.HashMap.empty[Vector[Int], (Boolean, Boolean)]
    (exhaustive ++ random).flatMap { w =>
      val expected = (1 to w.length).toList.map(n => answers.getOrElseUpdate(w.take(n), {
        val word = w.take(n).map(alphabet)
        (Interpreter.accepts(wide, word), ref.accepts(word.toList))
      }))
      relations.filter { (r, h) =>
        h.holdsOn(w) != expected.map((d, c) => r match
          case "equivalent" => d == c
          case "subset"     => !d || c
          case _            => !d || !c)
      }.map((r, _) => (r, w.map(alphabet).mkString))
    }.take(3).toList

  test("Horn clauses: the transition system of two programs decides every prefix as the interpreters do") {
    val rng = Random(77)
    var state = 0
    var compared = 0
    for i <- 0 until 150 do
      val a = randomCrasp(rng, 1 + rng.nextInt(4))
      val b = randomCrasp(rng, 1 + rng.nextInt(4))
      val p = FromCrasp.translate(a, "Out", 30)
      for ref <- List(Cli.DraspReference.Crasp(a, "Out"), Cli.DraspReference.Crasp(b, "Out"),
          Cli.DraspReference.Drasp(FromCrasp.translate(b, "Out", 30))) do
        // ToLustre has no windows that start at the current position, reads an end 0 as the start, and ignores an
        // end without a start, which the parser does not produce.
        val windows = List("Some(0)", "None,Some(").exists(ref.toString.contains)
        val lustre = ref.isInstanceOf[Cli.DraspReference.Drasp] || (!windows &&
          scala.util.Try(ref.nodes(ToLustre.alphabetMap(ref.alphabet))).isSuccess)
        if ref.alphabet == p.alphabet.toSet && lustre then
          compared += 1
          assertEquals(hornMismatches(p, ref, 5, rng), Nil, s"$i\n$a\n$b")
          state = math.max(state, horn("equivalent", p, ref).state.length)
    assert(state >= 4 && compared >= 60, (state, compared))
  }

  test("Horn clauses: programs of the learner, two by two, over one to three letters") {
    val rng = Random(5)
    for letters <- List(List("a"), List("a", "b"), List("a", "b", "c")); i <- 0 until 25 do
      def learned(seed: Int): Program =
        val samples = List.fill(14)(Vector.fill(1 + rng.nextInt(7))(letters(rng.nextInt(letters.length)))).distinct
          .map(w => (w: IndexedSeq[String], rng.nextBoolean()))
        Learn.program(letters, Learn.learn(Learn.Data(letters, samples),
          Learn.Config(iters = 150, restarts = 1, seed = seed, positions = 30)).params, 30)
      val (p, q) = (learned(2 * i), learned(2 * i + 1))
      assertEquals(hornMismatches(p, Cli.DraspReference.Drasp(q), if letters.length == 3 then 4 else 6, rng), Nil,
        s"${Render.program(p)}\n${Render.program(q)}")
  }

  test("Horn clauses: B-RASP translations against B-RASP programs, equal ones and others") {
    val rng = Random(2032)
    var differ = 0
    for i <- 0 until 16 do
      val List(x, y) = List.fill(2)(randomBrasp(rng, List("a", "b"), 2 + rng.nextInt(5))): @unchecked
      val ref = Cli.DraspReference.Brasp(x, render(x))
      assertEquals(hornMismatches(FromBrasp.translate(x, 30), ref, 6, rng), Nil, s"$i\n${render(x)}")
      assertEquals(hornMismatches(FromBrasp.translate(y, 30), ref, 6, rng), Nil, s"$i\n${render(x)}\n${render(y)}")
      if words(x.alphabet, 6, 1).exists(w => Brasp.accepts(x, w) != Brasp.accepts(y, w)) then differ += 1
    assert(differ >= 5, differ)
  }

  test("drasp verify: a D-RASP reference outside the Lustre encoding is unsupported") {
    val f = java.nio.file.Files.createTempFile("rightmost", ".json")
    f.toFile.deleteOnExit()
    java.nio.file.Files.writeString(f, Codec.write(reading(FromBrasp.translate(Brasp.parse(
      "alphabet a b\na = symbol a\nf = rightmost(true, a@j)\noutput f\n"), 9), Rat(3, 5))))
    val (err, v) = verified("equivalent", Codec.read(java.nio.file.Files.readString(referenceFile("tomita-1", true))), f)
    assertEquals(v.code, 1)
    assert(err.contains("the reference is outside the Lustre encoding"), err)
  }

  /** The program with every threshold 1/2 of its comparisons replaced by t. */
  def reading(p: Program, t: Rat): Program = mapped(p) {
    case BExpr.Ge(l, NExpr.Const(x)) if x == Rat.Half => BExpr.Ge(l, NExpr.Const(t))
    case b                                            => b
  }

  /** The program with f applied to every condition of its element-wise operations, from the inside out. */
  def mapped(p: Program)(f: BExpr => BExpr): Program =
    def b(x: BExpr): BExpr = f(x match
      case BExpr.Ge(l, r)     => BExpr.Ge(n(l), n(r))
      case BExpr.Eq(l, r)     => BExpr.Eq(n(l), n(r))
      case BExpr.Mod(y, m, r) => BExpr.Mod(n(y), m, r)
      case BExpr.Not(y)       => BExpr.Not(b(y))
      case BExpr.And(ys)      => BExpr.And(ys.map(b))
      case BExpr.Or(ys)       => BExpr.Or(ys.map(b))
      case other              => other)
    def n(x: NExpr): NExpr = x match
      case NExpr.CoordAt(v, k, i) => NExpr.CoordAt(v, k, n(i))
      case NExpr.Sum(ts)          => NExpr.Sum(ts.map(n))
      case NExpr.Scale(k, y)      => NExpr.Scale(k, n(y))
      case NExpr.Ind(y)           => NExpr.Ind(b(y))
      case other                  => other
    p.copy(ops = p.ops.map {
      case Op.ElementWise(name, inputs, Output.Numerical(parts)) => Op.ElementWise(name, inputs, Output.Numerical(
        parts.map { case Part.Scalar(e) => Part.Scalar(n(e)); case c => c }))
      case Op.ElementWise(name, inputs, Output.OneHot(size, i)) => Op.ElementWise(name, inputs, Output.OneHot(size, n(i)))
      case other => other
    })

  def attention(p: Program)(f: Logits.Attention => Logits.Attention): Program = p.copy(ops = p.ops.map {
    case Op.Select(n, q, k, a: Logits.Attention) => Op.Select(n, q, k, f(a))
    case other                                   => other
  })

  test("attention weights: the average reads the chosen position for base 2, and not for a smaller base") {
    val rng = Random(7)
    // The definition of the weights, apart from the interpreter; base 2 is the one of Logits.Attention.
    def wrong(base: Rat, length: Int): Int = (0 until 400).count { _ =>
      val i = rng.nextInt(length)
      val holds = Vector.fill(i)(rng.nextInt(3) > 0)
      val x = Vector.fill(i + 1)(rng.nextBoolean())
      val leftmost = rng.nextBoolean()
      def power(n: Int): Rat = (0 until n).foldLeft(Rat.One)((acc, _) => acc * base)
      val w = Vector.tabulate(i + 1)(k =>
        if k == i then (if leftmost then Rat.One / power(i + 1) else Rat.One)
        else if !holds(k) then Rat.Zero
        else if leftmost then Rat.One / power(k + 1) else power(k + 1))
      val chosen = (0 until i).filter(holds)
      val c = if chosen.isEmpty then i else if leftmost then chosen.min else chosen.max
      val average = w.indices.filter(x(_)).foldLeft(Rat.Zero)((a, k) => a + w(k)) / w.foldLeft(Rat.Zero)(_ + _)
      assert(base != Rat.int(2) || average != Rat.Half)
      (average >= Rat.Half) != x(c)
    }
    assertEquals(wrong(Rat.int(2), 80), 0)
    assert(wrong(Rat(3, 2), 80) > 20)
  }

  test("D-RASP in Lustre: random B-RASP translations accept as the interpreter does, also on long words") {
    val rng = Random(2029)
    var nontrivial = 0
    for _ <- 0 until 200 do
      val letters = List("a", "b", "c").take(1 + rng.nextInt(3))
      val source = randomBrasp(rng, letters, 2 + rng.nextInt(6))
      val p = FromBrasp.translate(source, 81)
      assertEquals(lustreMismatches(p, if letters.length == 3 then 5 else 6), Nil, source.toString)
      val codes = p.alphabet.zipWithIndex.toMap
      val run = LustreRun(DraspLustre.translate(p, "MAIN", "IN", "Out", codes).node)
      val word = Vector.fill(80)(letters(rng.nextInt(letters.length)))
      val values = Interpreter.run(p, word)
      for (a, i) <- word.zipWithIndex do
        assertEquals(run.step(codes(a)), Interpreter.coord(values.at(p.output, i + 1), 0) > Rat.Half,
          s"$source\n${word.take(i + 1).mkString}")
      if words(letters, 6, 1).map(Interpreter.accepts(p, _)).toSet.size == 2 then nontrivial += 1
    assert(nontrivial >= 45, nontrivial)
  }

  test("B-RASP translations for more positions: the codes change, and nothing else") {
    val rng = Random(2031)
    for _ <- 0 until 100 do
      val source = randomBrasp(rng, List("a", "b"), 2 + rng.nextInt(6))
      assertEquals(Program.withPositions(FromBrasp.translate(source, 9), 31), FromBrasp.translate(source, 31))
    // A counterexample may be longer than the words of the program.
    val p = Program.withPositions(FromBrasp.translate(Brasp.parse(lastOfAB), 3), 12)
    assert(Interpreter.accepts(p, Vector.fill(10)("a")))
  }

  /** The output, the code and the counterexample of drasp verify against a B-RASP program. */
  def againstBrasp(p: Program, text: String, route: String): (String, Int, Option[List[String]]) =
    val bytes = java.io.ByteArrayOutputStream()
    val stream = java.io.PrintStream(bytes)
    val v = Cli.draspVerifyProgram("equivalent", p, Cli.DraspReference.Brasp(Brasp.parse(text), text), 60, Some(kind2),
      None, Cli.Out(stream, stream), Cli.DraspSolvers(route))
    (bytes.toString, v.code, v.witness)

  private def attentionRoutes: List[String] =
    def has(path: String) = java.nio.file.Files.isRegularFile(java.nio.file.Path.of(path))
    List("kind2" -> has(kind2), "kind2-ts" -> has(kind2),
      "chc" -> (raspv.util.Proc.which("z3").isDefined && has("../eldarica/eld"))).filter(_._2).map(_._1)

  private val letters3 = "alphabet a b c\na = symbol a\nb = symbol b\nc = symbol c\n"
  private val lastOfAB = letters3 + "f = rightmost(a@j | b@j, a@j)\noutput f\n"
  private val accented = "alphabet é ö c\na = symbol é\nb = symbol ö\nf = rightmost(a@j | b@j, a@j)\noutput f\n"

  test("drasp verify: B-RASP translations are proved against their B-RASP programs, on every route") {
    val letters = letters3
    val fine = List(
      lastOfAB,
      letters + "f = leftmost(!c@j & (a@i | b@j), b@j)\ng = rightmost(f@j, a@j)\nh = (g | f) & !c\noutput h\n",
      accented,
      letters + "s = bos\nf = rightmost(a@i & a@j | b@i & b@j, s@j | !f0@j)\noutput f\n".replace("f0", "c"))
    for text <- fine; route <- attentionRoutes do
      val (log, code, _) = againstBrasp(FromBrasp.translate(Brasp.parse(text), 30), text, route)
      assertEquals(code, 0, s"$route\n$text\n$log")
  }

  test("drasp verify: errors planted in B-RASP translations are refuted with confirmed words, on every route") {
    val right = lastOfAB
    val p = FromBrasp.translate(Brasp.parse(right), 30)
    val planted = List(
      "leftmost" -> attention(p)(a => a.copy(leftmost = true)),
      "no test for an empty choice" -> mapped(
          FromBrasp.translate(Brasp.parse(right.replace("| b@j, a@j", "| b@j, !b@j")), 30)) {
        case BExpr.And(xs) => BExpr.And(xs.filter { case BExpr.Not(BExpr.Ge(_: NExpr.CoordAt, _)) => false; case _ => true })
        case b => b },
      "another score" -> FromBrasp.translate(Brasp.parse(right.replace("a@j | b@j", "a@j | c@j")), 30),
      "another value" -> FromBrasp.translate(Brasp.parse(right.replace(", a@j)", ", b@j)")), 30),
      "threshold 0" -> reading(p, Rat.Zero),
      "letters outside ASCII" -> attention(FromBrasp.translate(Brasp.parse(accented), 30))(_.copy(leftmost = true)))
    for (name, q) <- planted; route <- attentionRoutes do
      val text = if name.startsWith("no test") then right.replace("| b@j, a@j", "| b@j, !b@j")
        else if name.startsWith("letters") then accented else right
      val (log, code, witness) = againstBrasp(q, text, route)
      assertEquals(code, 2, s"$route: $name\n$log")
      val w = witness.get.toVector
      assertNotEquals(Interpreter.accepts(q, w), Brasp.accepts(Brasp.parse(text), w), s"$route: $name")
  }

  test("drasp verify: the Lustre node of a B-RASP reference, by simulation") {
    val rng = Random(2030)
    val m = raspv.crasp.ToLustre.alphabetMap(Set("a", "b", "c", "EOS", "ETERNITY"))
    for _ <- 0 until 12 do
      val x = randomBrasp(rng, List("a", "b", "c"), 2 + rng.nextInt(4))
      val ref = Cli.DraspReference.Brasp(x, render(x))
      assertEquals(Brasp.parse(render(x)), x)
      val node = ref.nodes(m).head
      for w <- words(x.alphabet, 5, 5) do
        val run = LustreRun(node)
        val got = w.map(a => run.step(m(a)))
        val want = (1 to 5).map(n => Brasp.accepts(x, w.take(n)))
        assertEquals(got.toList, want.toList, s"$x\n$w")
  }

  def render(p: Brasp.Program): String =
    def e(x: Expr, at: Boolean): String = x match
      case Expr.Const(b)   => b.toString
      case Expr.Ref(n, q)  => if at then s"$n@${if q == Position.I then "i" else "j"}" else n
      case Expr.Not(y)     => s"!(${e(y, at)})"
      case Expr.And(ys)    => ys.map(y => s"(${e(y, at)})").mkString(" & ")
      case Expr.Or(ys)     => ys.map(y => s"(${e(y, at)})").mkString(" | ")
    val lines = p.defs.map {
      case Def.Bos(n)             => s"$n = bos"
      case Def.Symbol(n, s)       => s"$n = symbol $s"
      case Def.Bool(n, x)         => s"$n = ${e(x, false)}"
      case Def.Rightmost(n, s, v) => s"$n = rightmost(${e(s, true)}, ${e(v, true)})"
      case Def.Leftmost(n, s, v)  => s"$n = leftmost(${e(s, true)}, ${e(v, true)})"
    }
    (s"alphabet ${p.alphabet.mkString(" ")}" :: lines ::: List(s"output ${p.output}")).mkString("", "\n", "\n")

  test("D-RASP in Lustre: attention selectors outside the lemma and selectors on averages are not encoded") {
    val codes = Map("a" -> 0, "b" -> 1)
    val p = FromBrasp.translate(Brasp.parse(
      "alphabet a b\na = symbol a\ng = rightmost(true, a@j)\nf = rightmost(g@i & a@j, g@j)\noutput f\n"), 9)
    DraspLustre.translate(p, "MAIN", "IN", "Out", codes)
    def reason(q: Program): String =
      q.kinds
      intercept[DraspLustre.Unsupported](DraspLustre.translate(q, "MAIN", "IN", "Out", codes)).getMessage
    for t <- List(Rat(3, 5), Rat(1, 3), Rat.One) do
      assert(reason(reading(p, t)).contains(s"compared with $t"), t)
    // A factor other than T, a constant, and a code that an element-wise operation reads.
    val code = p.ops.collectFirst { case Op.ElementWise(n, _, Output.OneHot(size, NExpr.Sum(ts))) => (n, size, ts) }.get
    def coded(ts: List[NExpr]): Program = p.copy(ops = p.ops.map {
      case Op.ElementWise(n, in, _) if n == code._1 => Op.ElementWise(n, in, Output.OneHot(code._2, NExpr.Sum(ts)))
      case other => other
    })
    assert(reason(coded(code._3.map { case NExpr.Scale(_, x) => NExpr.Scale(Rat.int(8), x); case x => x }))
      .contains("the factor 8"))
    assert(reason(coded(code._3 :+ NExpr.Const(Rat.int(9)))).contains("adds a constant"))
    val read = Op.ElementWise("extra", List(code._1), Output.Numerical(List(Part.Scalar(NExpr.Ind(BExpr.Is(code._1, 3))))))
    assert(reason(p.copy(ops = p.ops :+ read)).contains("extra reads"))
    // Two selectors, a value that is not 0/1, and an average read as a number.
    val twice = p.copy(ops = p.ops.map {
      case Op.Aggregate(n, List(s), v) => Op.Aggregate(n, List(s, s), v)
      case other                       => other
    })
    assert(reason(twice).contains("selectors of the forms"))
    val halves = p.copy(ops = p.ops.map {
      case Op.ElementWise(n, in, Output.Numerical(Part.Scalar(e) :: rest)) if rest.nonEmpty =>
        Op.ElementWise(n, in, Output.Numerical(Part.Scalar(NExpr.Scale(Rat.Half, e)) :: rest))
      case other => other
    })
    assert(reason(halves).contains("is not 0 or 1 by its definition"))
    val summed = mapped(p) {
      case BExpr.Ge(l, r) => BExpr.Ge(NExpr.Scale(Rat.int(2), l), r)
      case b              => b
    }
    assert(reason(summed).contains("read other than by comparing"))
    intercept[DraspLustre.Unsupported](DraspLustre.translate(decoded("tomita-7"), "MAIN", "IN", "Out", codes))
  }

  test("D-RASP learner: selector weights 2^A are exact at the learner's scale and digits") {
    for a <- -6 to 6 do assertEquals(Rat.exp(Learn.Ln2 * Rat.int(a), Learn.Digits), Rat.pow2(a), s"A = $a")
  }

  test("D-RASP learner: its programs, also after a round trip through JSON, get exactly the samples wrong that it counts") {
    val rng = Random(7)
    val letters = List("a", "b")
    def word(n: Int) = IndexedSeq.fill(n)(letters(rng.nextInt(2)))
    val languages: List[IndexedSeq[String] => Boolean] = List(
      w => w.count(_ == "a") == w.count(_ == "b"),
      w => !w.containsSlice(Seq("b", "a")),
      w => w.length % 3 == 1 || w.head == "b",
      _ => rng.nextBoolean())
    var fitted = 0
    for (language, i) <- languages.zipWithIndex do
      val samples = (1 to 60).map(_ => { val w = word(1 + rng.nextInt(10)); (w, language(w)) })
      for seed <- 0 until 2 do
        val c = Learn.Config(iters = 1000, restarts = 1, seed = seed, positions = 12)
        val r = Learn.learn(Learn.Data(letters, samples), c)
        val p = Learn.program(letters, r.params)
        val q = Codec.read(Codec.write(p))
        for (prog, name) <- List((p, "learned"), (q, "read back")) do
          assertEquals(samples.count((w, l) => Interpreter.accepts(prog, w) != l), r.errors,
            s"language $i, seed $seed, $name")
        if r.errors == 0 then fitted += 1
    assert(fitted >= 2, s"only $fitted runs fit their samples")
  }

  test("D-RASP learner: a program built for longer words runs on them, as synthesis needs for long counterexamples") {
    val letters = List("a", "b")
    val samples = Vector(Vector("a", "b") -> true, Vector("b") -> false, Vector("a", "a") -> false,
      Vector("a", "b", "a", "b") -> true, Vector("a", "b", "a") -> false, Vector("b", "a") -> false)
    val r = Learn.learn(Learn.Data(letters, samples), Learn.Config(iters = 2000, restarts = 2, positions = 8))
    val p = Learn.program(letters, r.params, 40)
    assert(p.positions >= 41, p.positions)
    val long = Vector.tabulate(40)(i => letters(i % 2))
    assertEquals(Interpreter.accepts(p, long), Interpreter.accepts(Learn.program(letters, r.params, 60), long))
  }

  /** The transformer of a program accepts the words that the interpreter accepts, and some of each kind. */
  def checkTransformer(p: Program, maxLength: Int, ws: List[Vector[String]]): Compile.Model =
    val m = Compile.compile(p, maxLength)
    val expected = ws.map(Interpreter.accepts(p, _))
    assert(expected.contains(true) && expected.contains(false), "the words do not distinguish anything")
    assertEquals(ws.zip(expected).filter((w, e) => m.accepts(w) != e).map(_._1.mkString).take(5), Nil)
    m

  test("transformers: C-RASP translations, with comparisons, offsets and the position modulo 3") {
    def file(name: String) = java.nio.file.Files.readString(
      java.nio.file.Path.of(s"../benchmarks/learning/reference/classic/$name.crasp"))
    val periodic = "ALPHABET: a b\n\nL = a\nA1 = #<(1) a\nCA = #a\nCB = #b\nP = % 3 = 1\n" +
      "Out = (CA = CB) | (P & 1 <= A1)\n"
    for text <- List(file("dyck-1"), file("tomita-4"), periodic) do
      val p = FromCrasp.translate(Parser.parse(text), "Out", 31)
      val m = checkTransformer(p, 30, words(p.alphabet, 7).toList ++ randomWords(p.alphabet, 40, 30, 3))
      assert(m.margins)
  }

  def randomWords(alphabet: List[String], count: Int, maxLength: Int, seed: Int): List[Vector[String]] =
    val rng = Random(seed)
    List.fill(count)(Vector.fill(8 + rng.nextInt(maxLength - 7))(alphabet(rng.nextInt(alphabet.length))))

  test("transformers: B-RASP translations on words of 60 letters, where the weights 2^(k+1) alone are too close") {
    val p = FromBrasp.translate(Brasp.parse("""alphabet a b
      |a = symbol a
      |afterA = rightmost(true, a@j)
      |firstA = leftmost(true, a@j)
      |out = afterA & !firstA
      |output out
      |""".stripMargin), 61)
    val m = checkTransformer(p, 60, words(p.alphabet, 6).toList ++ randomWords(p.alphabet, 40, 60, 5))
    assert(m.sharpened && m.margins)
  }

  test("transformers: the decompiled programs, by their logits") {
    for name <- List("tomita-2", "abcde-plus", "abd-bc", "tomita-7") do
      val p = decoded(name)
      val accepted = Map("abcde-plus" -> Vector("a", "b", "c", "d", "d", "e")).get(name).toList
      val ws = words(p.alphabet, if p.alphabet.length > 2 then 4 else 8).toList ++ accepted
      val m = checkTransformer(p, 20, ws)
      for w <- ws.take(200) do
        val (run, y) = (Interpreter.run(p, w), m.logits(w))
        for i <- 0 to w.length; c <- m.outputs.indices do
          val x = run.logit(i, c)
          val exact = java.math.BigDecimal(x.num.bigInteger).divide(java.math.BigDecimal(x.den.bigInteger),
            java.math.MathContext.DECIMAL64).doubleValue
          assertEqualsDouble(y(i)(c), exact, 1e-2, s"$name, ${w.mkString}, $i, $c")
  }

  test("transformers: a learned program") {
    val letters = List("a", "b")
    val samples = words(letters, 6, 1).map(w => (w: IndexedSeq[String], w.count(_ == "a") > w.count(_ == "b"))).toVector
    val r = Learn.learn(Learn.Data(letters, samples), Learn.Config(iters = 4000, restarts = 2, seed = 1, positions = 21))
    checkTransformer(Learn.program(letters, r.params, 20), 20, words(letters, 8).toList ++ randomWords(letters, 30, 20, 9))
  }

  test("transformers: a program that reads pos has no transformer for longer words than its positions") {
    val p = FromBrasp.translate(Brasp.parse("alphabet a b\na = symbol a\nf = rightmost(true, a@j)\noutput f\n"), 9)
    intercept[Unsupported](Compile.compile(p, 9))
    Compile.compile(p, 8)
  }

  test("bottom-up learner: random facts mean the same in Synthesis, in C-RASP and in D-RASP") {
    import raspv.variants.{Synthesis, VariantCli}
    import Synthesis.{B, N}
    val rng = Random(7)
    for letters <- List(List("a"), List("a", "b"), List("a", "b", "c")) do
      def fact(depth: Int): B =
        def x = fact(depth - 1)
        rng.nextInt(if depth == 0 then 3 else 10) match
          case 0     => B.Tok(rng.nextInt(letters.length))
          case 1     => B.Start
          case 2     => { val m = 2 + rng.nextInt(2); B.Mod(m, rng.nextInt(m)) }
          case 3     => B.Not(x)
          case 4     => B.And(x, x)
          case 5     => B.Or(x, x)
          case 6     => B.Prev(x)
          case 7     => B.Ever(x)
          case _     => B.Cmp(List.fill(1 + rng.nextInt(2))((List(-2, -1, 1, 2)(rng.nextInt(4)), rng.nextInt(4) match
            case 0 => N.Pos
            case 1 => N.Own
            case _ => N.Count(x))), rng.nextInt(5) - 2, rng.nextBoolean())
      val ws = VariantCli.words(letters).take(130).takeWhile(_.length <= 12).map(_.toVector).toVector
      val d = Synthesis.Words(letters, ws)
      for i <- 1 to 40 do
        val e = fact(3)
        val source = Synthesis.DraspDialect.print(letters, e)
        val ends = d.ends(d.value(e))
        val c = try Parser.parse(source) catch case x: CraspSyntaxError => fail(s"${x.getMessage}\n$source")
        val p = FromCrasp.translate(c, "Out", 41)
        for (w, k) <- ws.zipWithIndex do
          val expected = (ends(k >> 6) >>> k & 1) != 0
          assertEquals(Evaluator(c).accepts(w), expected, s"C-RASP on ${w.mkString}:\n$source")
          assertEquals(Interpreter.accepts(p, w), expected, s"D-RASP on ${w.mkString}:\n$source")
  }

  test("drasp synthesize: the bottom-up learner and the search are the default, and options switch both off") {
    val dir = java.nio.file.Files.createTempDirectory("raspv-default")
    // The reference is b*; Kind2 is a stand-in that decides nothing, so only the search can refute.
    val fake = java.nio.file.Files.writeString(dir.resolve("kind2"), "#!/bin/sh\ncat > /dev/null\n" +
      "echo '<Results><Property name=\"P\"><Answer>unknown</Answer></Property></Results>'\n")
    fake.toFile.setExecutable(true)
    def run(samples: String, alphabet: String, options: String*): (Int, String, String) =
      val data = java.nio.file.Files.writeString(dir.resolve("train.csv"), samples)
      val log = dir.resolve("log.jsonl")
      java.nio.file.Files.deleteIfExists(log)
      val err = java.io.ByteArrayOutputStream()
      val saved = System.err
      System.setErr(java.io.PrintStream(err))
      val code = try Console.withOut(java.io.ByteArrayOutputStream()) {
        Cli.main(List("drasp", "synthesize", "--data", data.toString, "--alphabet", alphabet, "--reference",
          referenceFile("tomita-1", true).toString, "--out", dir.resolve("o.json").toString, "--log", log.toString, "--kind2", fake.toString,
          "--rounds", "1", "--unknown-retries", "0") ++ options) }
      finally System.setErr(saved)
      (code, if java.nio.file.Files.exists(log) then java.nio.file.Files.readString(log) else "", err.toString)
    val two = "+,b\n+,bb\n"
    val (code, log, _) = run(two, "a,b")
    assertEquals(code, 2, log)
    assert(log.contains("\"operations\"") && log.contains("\"verify_route\": \"search\""), log)
    val (older, olderLog, _) = run(two, "a,b", "--learner", "template", "--no-search", "--iters", "200", "--restarts", "1")
    assertEquals(older, 3, olderLog)
    assert(olderLog.contains("\"parameters\"") && !olderLog.contains("verify_route"), olderLog)
    // Options that the default learner would ignore.
    for o <- List("--iters", "--restarts", "--heads1", "--features", "--heads2", "--outputs", "--range") do
      val (stopped, none, message) = run(two, "a,b", o, "2")
      assertEquals((stopped, none), (1, ""), message)
      assert(message.contains(o) && message.contains("--learner template"), message)
  }

  test("bottom-up learner: other symbols than a to z, up to 26, and the same search under other names") {
    import raspv.variants.VariantCli
    def learned(letters: List[String]) =
      val ws = VariantCli.words(letters).take(254).map(_.toIndexedSeq).toVector
      // An even number of the second symbol, and the last symbol is the first one.
      Cli.draspBottomUp(letters, ws.map(w => (w, w.count(_ == letters(1)) % 2 == 0 && w.last == letters.head)), 1, 1, Set.empty, 7)._1
    val (ab, digits) = (learned(List("a", "b")), learned(List("0", "1")))
    assertEquals(digits.alphabet, List("0", "1"))
    assertEquals(digits.copy(alphabet = ab.alphabet), ab)
    for w <- VariantCli.words(List("0", "1")).take(500) do
      assertEquals(Interpreter.accepts(Codec.read(Codec.write(digits)), w.toVector), Interpreter.accepts(ab, w.map(x => if x == "0" then "a" else "b").toVector), w.mkString)
    val many = ('0' to '9').map(_.toString).toList ++ ('A' to 'Z').map(_.toString)
    val e = intercept[IllegalArgumentException](learned(many))
    assert(e.getMessage.contains("--learner template"), e.getMessage)
  }

  test("drasp synthesize: a language over 0 and 1 is proved with the defaults") {
    assume(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(kind2)), "Kind2 is not installed")
    import java.nio.file.{Files, Path}
    val dir = Files.createTempDirectory("raspv-digits")
    val ab = Codec.read(Files.readString(Path.of("../benchmarks/drasp/references/classic/tomita-4.json")))
    val reference = Files.writeString(dir.resolve("reference.json"), Codec.write(ab.copy(alphabet = List("0", "1"))))
    val data = Files.writeString(dir.resolve("train.csv"), words(List("0", "1"), 6, 1).map(w =>
      s"${if Interpreter.accepts(ab, w.map(x => if x == "0" then "a" else "b").toVector) then "+" else "-"},${w.mkString}\n").mkString)
    val out = dir.resolve("o.json")
    val code = Console.withOut(java.io.ByteArrayOutputStream()) {
      Cli.main(List("drasp", "synthesize", "--data", data.toString, "--alphabet", "0,1", "--reference", reference.toString,
        "--out", out.toString, "--kind2", kind2)) }
    assertEquals(code, 0)
    assertEquals(Codec.read(Files.readString(out)).alphabet, List("0", "1"))
  }

  test("growing learner: the further stages find what the four stages cannot, and change nothing that these find") {
    import raspv.variants.{Synthesis, VariantCli}
    import Synthesis.DraspDialect
    def subsequence(u: String)(w: String) = { val it = w.iterator; u.forall(c => it.contains(c)) }
    def dyck(h: Int)(w: String) = { val s = w.scanLeft(0)((n, c) => n + (if c == 'a' then 1 else -1)); s.min >= 0 && s.max <= h && s.last == 0 }
    val cases = List[(String, String, String => Boolean)](
      ("a", "length 2 mod 5", _.length % 5 == 2),
      ("abc", "no subsequence cab", w => !subsequence("cab")(w)),
      ("ab", "factor baab", _.contains("baab")),
      ("abc", "exactly one of the factors ac, bc", w => w.contains("ac") != w.contains("bc")),
      ("ab", "at most 4 letters a more than b", w => w.count(_ == 'a') <= w.count(_ == 'b') + 4))
    for (alphabet, name, member) <- cases do
      val letters = alphabet.map(_.toString).toList
      val ws = VariantCli.words(letters).takeWhile(_.length <= 40).take(3000).map(_.toIndexedSeq).toVector
      val samples = ws.take(1100).map(w => (w, member(w.mkString)))
      assert(Synthesis.learn(letters, samples, DraspDialect, 1).errors > 0, name)
      val (program, r) = Cli.draspBottomUp(letters, samples, 1, 1, Set.empty, 40, grow = true)
      assertEquals(r.errors, 0, name)
      assert(r.stage > 4, name)
      for w <- ws do assertEquals(Interpreter.accepts(program, w), member(w.mkString), s"$name: ${w.mkString}")
    // Where the four stages find a program, it is the same one.
    val letters = List("a", "b")
    val easy = VariantCli.words(letters).take(500).map(w => (w.toIndexedSeq, dyck(3)(w.mkString))).toVector
    assertEquals(Synthesis.learn(letters, easy, DraspDialect, 1, grow = true), Synthesis.learn(letters, easy, DraspDialect, 1))
    assertEquals(Synthesis.learn(letters, easy, DraspDialect, 1).errors, 0)
  }

  test("drasp synthesize: more counterexamples per round, with their labels") {
    import java.nio.file.{Files, Path}
    val dir = Files.createTempDirectory("raspv-more")
    val data = Files.writeString(dir.resolve("train.csv"), "+,ab\n-,ba\n")
    val ref = Codec.read(Files.readString(Path.of("../benchmarks/drasp/references/classic/anbn.json")))
    val fake = Files.writeString(dir.resolve("kind2"), "#!/bin/sh\ncat > /dev/null\n" +
      "echo '<Results><Property name=\"P\"><Answer>unknown</Answer></Property></Results>'\n")
    fake.toFile.setExecutable(true)
    def run(options: String*) =
      val log = dir.resolve("log.jsonl")
      Files.deleteIfExists(log)
      Console.withOut(java.io.ByteArrayOutputStream()) {
        Cli.main(List("drasp", "synthesize", "--data", data.toString, "--alphabet", "a,b", "--reference",
          "../benchmarks/drasp/references/classic/anbn.json", "--out", dir.resolve("o.json").toString, "--log", log.toString,
          "--kind2", fake.toString, "--rounds", "2", "--unknown-retries", "0") ++ options) }
      Files.readString(log).linesIterator.map(l => raspv.util.Json.parse(l)).toList
    val first = run("--more-words", "6").head
    val more = first("more").arr.map(_.str)
    assert(more.nonEmpty && more.length <= 6 && more.distinct == more, more.toString)
    for m <- more do assertEquals(Interpreter.accepts(ref, m.drop(1).map(_.toString)), m.head == '+', m)
    assert(run("--more-words", "0").head.get("more").isEmpty && run("--learner", "bottom-up").head.get("more").isEmpty)
  }

  test("bottom-up learner: finds programs for three languages that the two-layer learner missed, and they are proved") {
    assume(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(kind2)), "Kind2 is not installed")
    import java.nio.file.{Files, Path}
    val dir = Files.createTempDirectory("raspv-bottom-up")
    for name <- List("ltt-one-ab", "ltt-two-ab", "lt-ab-not-ba") do
      val reference = s"../benchmarks/drasp/references/subregular/$name.json"
      val ref = Cli.DraspReference.read(reference)
      // By hand, with two layers.
      assertEquals(verified("equivalent", Codec.read(Files.readString(Path.of(s"src/test/resources/drasp/$name.json"))), Path.of(reference))._2.code, 0, name)
      val data = Files.writeString(dir.resolve("train.csv"), words(ref.alphabet.toList.sorted, 4, 1)
        .map(w => s"${if ref.accepts(w.toList) then "+" else "-"},${w.mkString}\n").mkString)
      val (out, log) = (dir.resolve("o.json"), dir.resolve("log.jsonl"))
      val code = Console.withOut(java.io.ByteArrayOutputStream()) {
        Cli.draspSynthesize(data.toString, ref.alphabet.toList.sorted.mkString(","), reference, out.toString, 10, Some(log.toString),
          120, 2, Some(kind2), Learn.Config(seed = 1), search = true, bottomUp = true) }
      assertEquals(code, 0, Files.readString(log))
      val p = Codec.read(Files.readString(out))
      for w <- words(ref.alphabet.toList.sorted, 6, 1) do assertEquals(Interpreter.accepts(p, w), ref.accepts(w.toList), s"$name on ${w.mkString}")
  }
