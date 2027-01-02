package raspv.drasp

import scala.collection.immutable.ListMap
import scala.collection.mutable
import raspv.crasp.*

final class Unsupported(message: String) extends Exception(message)

/** C-RASP to D-RASP, with RASPV's semantics of C-RASP (raspv.crasp.Evaluator:
  * positions 0..n-1 of w, which are D-RASP positions 1..n after BOS).
  *
  * Every Boolean is a 0/1 variable that is 0 at BOS. A comparison is put in
  * the form sum_P c_P #P + L >= 0 piece by piece: the conditionals, min and
  * max of its count terms give guards, #P are the prefix counts and L is the
  * local part (constants and the windowed counts #<, read from earlier
  * positions with one shift selector per offset). For each value e that L can
  * take, one coordinate of a uniform aggregate holds (sum_P c_P #P + e) / N,
  * where N is the number of positions so far: the value at a position is
  * sum_P c_P [P] + e [BOS]. Its sign is the comparison's verdict, and rounding
  * down keeps the sign, so the translation is exact at every precision p >= 0.
  * `%` reads the position. Programs without #< and % need no positional
  * variable. Programs that recurse (through #< or at the same position) are
  * outside the fragment. */
object FromCrasp:
  /** With `symbols`, pairs of an output symbol and a Boolean rule, the program outputs at every position the symbol
    * whose rule holds (none if no rule or several hold), instead of accepting by `output`. */
  def translate(program: CRASP, output: String = "Out", positions: Int = 301, symbols: List[(String, String)] = Nil): Program =
    Translation(program, output, positions, symbols).run()

  private final case class Piece(guards: List[(String, Boolean)], coeffs: ListMap[String, Int],
      locals: ListMap[String, Int], const: Int)

  /** The readout that outputs the symbol whose 0/1 variable is 1 (none if no variable or several are). */
  def readout(symbols: List[(String, String)]): Option[SymbolOutput] =
    Option.when(symbols.nonEmpty)(SymbolOutput(symbols.map(_._1),
      symbols.indices.toList.map(k => Projection(symbols(k)._2,
        Vector(Vector.tabulate(symbols.length)(c => if c == k then Rat.One else Rat.Zero)))),
      Vector.fill(symbols.length)(Rat.Zero)))

  private final class Translation(program: CRASP, outputRule: String, positions: Int, symbols: List[(String, String)] = Nil):
    private val alphabet = program.alphabet.toList.sorted(using PyOrdering)
    private val bools = mutable.LinkedHashMap.empty[String, (String, BoolExpr)]
    private val counts = mutable.LinkedHashMap.empty[String, CountExpr]
    program.boolRules.foreach(r => bools(r.name.toLowerCase) = (r.name, r.body))
    program.countRules.foreach(r => counts(r.name.toLowerCase) = r.body)
    private val b = Builder(program.boolRules.map(_.name) ++ program.countRules.map(_.name))
    private val ruleVars = mutable.HashMap.empty[String, String]
    private val exprVars = mutable.HashMap.empty[BoolExpr, String]
    private val fetches = mutable.HashMap.empty[(String, Int), String]
    private val shifts = mutable.HashMap.empty[Int, String]
    private var anonymous = 0
    private val bos = BExpr.Is(Program.Token, 0)

    def run(): Program =
      checkAcyclic()
      val out = if symbols.isEmpty then ruleVar(outputRule) else ""
      val readout = FromCrasp.readout(symbols.map((x, r) => x -> ruleVar(r)))
      val p = Program.prune(Program(alphabet, positions, b.ops.toList, out, "C-RASP", symbols = readout))
      p.kinds
      p

    // -- dependencies ------------------------------------------------------------

    private def deps(e: Syntax): List[(Boolean, String)] = e match
      case BoolAtomBoolRule(n)           => List((true, n.toLowerCase))
      case CountAtomCountRule(n)         => List((false, n.toLowerCase))
      case CountExprConditional(n, x, y) => (true, n.toLowerCase) :: deps(x) ++ deps(y)
      case _                             => Ast.children(e).flatMap(deps)

    private def checkAcyclic(): Unit =
      val done = mutable.Set.empty[(Boolean, String)]
      val active = mutable.LinkedHashSet.empty[(Boolean, String)]
      def visit(node: (Boolean, String)): Unit =
        if active.contains(node) then
          throw Unsupported(s"${node._2} depends on itself (through #< or at the same position); the translation " +
            "covers programs without recursion only")
        if !done.contains(node) then
          active += node
          val body: Syntax =
            if node._1 then bools.getOrElse(node._2, throw DraspError(s"no Boolean rule '${node._2}'"))._2
            else counts.getOrElse(node._2, throw DraspError(s"no count rule '${node._2}'"))
          deps(body).foreach(visit)
          active -= node
          done += node
      for r <- if symbols.isEmpty then List(outputRule) else symbols.map(_._2) do visit((true, r.toLowerCase))

    // -- Boolean variables ---------------------------------------------------------

    private def ruleVar(name: String): String =
      val key = name.toLowerCase
      ruleVars.get(key) match
        case Some(v) => v
        case None =>
          val (written, body) = bools.getOrElse(key, throw DraspError(s"no Boolean rule '$name'"))
          val v = body match
            case BoolAtomBoolRule(other) => ruleVar(other)
            case _                       => define(b.claim(written), body)
          ruleVars(key) = v
          v

    private def exprVar(e: BoolExpr): String = e match
      case BoolAtomBoolRule(n) => ruleVar(n)
      case _ =>
        exprVars.get(e) match
          case Some(v) => v
          case None =>
            val base = e match
              case BoolAtomInitial(c) if c.forall(_.isLetterOrDigit) => s"Q$c"
              case _ =>
                anonymous += 1
                s"b$anonymous"
            val v = define(b.fresh(base), e)
            exprVars(e) = v
            v

    /** The element-wise operation [not BOS and e], after the aggregate its comparisons read. */
    private def define(name: String, e: BoolExpr): String =
      val tests = Tests(name)
      val cond = bexpr(e, tests)
      tests.emit()
      val body = and(List(BExpr.Not(bos), cond))
      val inputs = (Program.Token :: Program.variables(body).toList.sorted).distinct
      b.add(Op.ElementWise(name, inputs, Output.Numerical(List(Part.Scalar(NExpr.Ind(body))))))

    /** The coordinates of the uniform aggregate of one Boolean's comparisons. */
    private final class Tests(owner: String):
      private var aggregate: String = null
      private val coords = mutable.ArrayBuffer.empty[NExpr]
      private val inputs = mutable.LinkedHashSet[String](Program.Token)

      /** Coordinates sum_P c_P [P] + e [BOS] for e = lo..hi; the aggregate and the index of lo. */
      def add(coeffs: List[(String, Int)], lo: Int, hi: Int): (String, Int) =
        if aggregate == null then aggregate = b.fresh(s"m_$owner")
        val base = coords.length
        for e <- lo to hi do
          val terms = coeffs.map((v, c) => scaled(c, NExpr.Coord(v, 0)))
          coords += sum(if e == 0 then terms else terms :+ scaled(e, NExpr.Ind(bos)))
        inputs ++= coeffs.map(_._1)
        (aggregate, base)

      def emit(): Unit =
        if aggregate != null then
          val value = b.fresh(s"v_$owner")
          b.add(Op.ElementWise(value, inputs.toList, Output.Numerical(coords.toList.map(Part.Scalar(_)))))
          b.add(Op.Aggregate(aggregate, Nil, value))

    private def bexpr(e: BoolExpr, tests: Tests): BExpr = e match
      case BoolExprAnd(l, r)       => and(List(bexpr(l, tests), bexpr(r, tests)))
      case BoolExprOr(l, r)        => or(List(bexpr(l, tests), bexpr(r, tests)))
      case BoolExprNot(x)          => not(bexpr(x, tests))
      case BoolAtomBoolRule(n)     => BExpr.Bit(ruleVar(n))
      case BoolAtomInitial(c) =>
        alphabet.indexOf(c) match
          case -1 => BExpr.Const(false)
          case k  => BExpr.Is(Program.Token, k + 1)
      case BoolAtomPositionPeriod(p, o) =>
        // RASPV position i is D-RASP position i + 1.
        if p <= 0 then BExpr.Const(false)
        else BExpr.Mod(NExpr.Sum(List(NExpr.Index(Program.Pos), NExpr.Const(-Rat.One))), p, o)
      case BoolAtomComparison(strict, l, r) => test(CountExprSubtract(r, l), if strict then 1 else 0, tests)
      case BoolAtomEqual(l, r) =>
        and(List(test(CountExprSubtract(r, l), 0, tests), test(CountExprSubtract(l, r), 0, tests)))

    /** diff - strict >= 0. */
    private def test(diff: CountExpr, strict: Int, tests: Tests): BExpr =
      or(pieces(diff).map { piece =>
        val guard = piece.guards.map((v, bit) => if bit then BExpr.Bit(v) else BExpr.Not(BExpr.Bit(v)))
        val k = piece.const - strict
        val locals = piece.locals.toList.filter(_._2 != 0)
        val coeffs = piece.coeffs.toList.filter(_._2 != 0)
        val local = sum(constant(k) :: locals.map((v, c) => scaled(c, NExpr.Coord(v, 0))))
        val check =
          if coeffs.isEmpty && locals.isEmpty then BExpr.Const(k >= 0)
          else if coeffs.isEmpty then BExpr.Ge(local, constant(0))
          else
            val lo = k + locals.map((_, c) => c min 0).sum
            val hi = k + locals.map((_, c) => c max 0).sum
            val (agg, base) = tests.add(coeffs, lo, hi)
            val coord = if lo == hi then NExpr.Coord(agg, base) else NExpr.CoordAt(agg, base - lo, local)
            BExpr.Ge(coord, constant(0))
        and(guard :+ check)
      })

    // -- count terms -------------------------------------------------------------------

    private def pieces(t: CountExpr): List[Piece] = t match
      case c: CountAtomConst => List(Piece(Nil, ListMap.empty, ListMap.empty, c.intValue))
      case CountAtomCountRule(n) =>
        pieces(counts.getOrElse(n.toLowerCase, throw DraspError(s"no count rule '$n'")))
      case CountAtomCounting(e, None, None) => List(Piece(Nil, ListMap(exprVar(e) -> 1), ListMap.empty, 0))
      case c @ CountAtomCounting(e, _, _) =>
        val offsets = Ast.offsets(c).getOrElse(Nil)
        List(Piece(Nil, ListMap.empty, ListMap.from(offsets.map(d => fetch(e, d) -> 1)), 0))
      case CountExprConditional(n, x, y) =>
        val g = ruleVar(n)
        guarded(g, true, pieces(x)) ++ guarded(g, false, pieces(y))
      case CountExprMin(x, y) =>
        val g = exprVar(BoolAtomComparison(false, x, y))
        guarded(g, true, pieces(x)) ++ guarded(g, false, pieces(y))
      case CountExprMax(x, y) =>
        val g = exprVar(BoolAtomComparison(false, y, x))
        guarded(g, true, pieces(x)) ++ guarded(g, false, pieces(y))
      case CountExprAdd(x, y)      => combine(pieces(x), pieces(y), 1)
      case CountExprSubtract(x, y) => combine(pieces(x), pieces(y), -1)

    private def consistent(guards: List[(String, Boolean)]): Option[List[(String, Boolean)]] =
      val merged = guards.distinct
      if merged.map(_._1).distinct.length == merged.length then Some(merged) else None

    private def guarded(g: String, bit: Boolean, ps: List[Piece]): List[Piece] =
      ps.flatMap(p => consistent(p.guards :+ (g, bit)).map(gs => p.copy(guards = gs)))

    private def plus(a: ListMap[String, Int], b: ListMap[String, Int], sign: Int): ListMap[String, Int] =
      b.foldLeft(a)((m, kv) => m.updated(kv._1, m.getOrElse(kv._1, 0) + sign * kv._2))

    private def combine(xs: List[Piece], ys: List[Piece], sign: Int): List[Piece] =
      for
        x <- xs
        y <- ys
        gs <- consistent(x.guards ++ y.guards)
      yield Piece(gs, plus(x.coeffs, y.coeffs, sign), plus(x.locals, y.locals, sign), x.const + sign * y.const)

    /** The value of e at offset d back (0 at BOS and before the word). */
    private def fetch(e: BoolExpr, d: Int): String =
      val v = exprVar(e)
      if d == 0 then v
      else
        fetches.get((v, d)) match
          case Some(f) => f
          case None =>
            val s = shifts.get(d) match
              case Some(s) => s
              case None =>
                val s = b.add(Op.Select(b.fresh(s"shift$d"), Program.Pos, Program.Pos, Logits.Shift(d)))
                shifts(d) = s
                s
            val f = b.add(Op.Aggregate(b.fresh(s"${v}_back$d"), List(s), v))
            fetches((v, d)) = f
            f

  // -- expression helpers ------------------------------------------------------------

  def constant(k: Int): NExpr = NExpr.Const(Rat.int(k))
  def scaled(c: Int, x: NExpr): NExpr = if c == 1 then x else NExpr.Scale(Rat.int(c), x)
  def sum(terms: List[NExpr]): NExpr =
    terms.filter(_ != NExpr.Const(Rat.Zero)) match
      case Nil      => NExpr.Const(Rat.Zero)
      case t :: Nil => t
      case ts       => NExpr.Sum(ts)
  def and(xs: List[BExpr]): BExpr =
    val all = xs.flatMap { case BExpr.And(ys) => ys; case y => List(y) }.filter(_ != BExpr.Const(true))
    // A letter test [token = a] already excludes BOS.
    val letter = all.exists { case BExpr.Is(Program.Token, k) => k != 0; case _ => false }
    val flat = if letter then all.filter(_ != BExpr.Not(BExpr.Is(Program.Token, 0))) else all
    if flat.contains(BExpr.Const(false)) then BExpr.Const(false)
    else flat match
      case Nil      => BExpr.Const(true)
      case y :: Nil => y
      case ys       => BExpr.And(ys)
  def not(x: BExpr): BExpr = x match
    case BExpr.Const(b) => BExpr.Const(!b)
    case BExpr.Not(y)   => y
    case y              => BExpr.Not(y)
  def or(xs: List[BExpr]): BExpr =
    val flat = xs.flatMap { case BExpr.Or(ys) => ys; case y => List(y) }.filter(_ != BExpr.Const(false))
    if flat.contains(BExpr.Const(true)) then BExpr.Const(true)
    else flat match
      case Nil      => BExpr.Const(false)
      case y :: Nil => y
      case ys       => BExpr.Or(ys)
