package raspv

import scala.util.Random
import raspv.brasp.Brasp
import raspv.brasp.Brasp.{Def, Expr, Position}
import raspv.crasp.*
import raspv.drasp.*

/** The D-RASP interpreter and the B-RASP and C-RASP translations, checked
  * against the in-process B-RASP and C-RASP evaluators. */
class DraspSuite extends munit.FunSuite:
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
