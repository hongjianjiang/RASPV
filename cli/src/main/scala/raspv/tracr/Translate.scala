package raspv.tracr

import scala.collection.mutable
import raspv.brasp.Brasp
import raspv.brasp.Brasp.{Def, Expr, Position}
import raspv.crasp.*

/** C-RASP to RASP. Letters, Booleans and counts are all categorical, so that
  * Tracr's numerical encodings, which round averages, are never used. A count
  * is the SelectorWidth of the positions so far whose key (the index where the
  * condition holds, -1 elsewhere) lies in the window. */
object FromCrasp:
  def translate(program: CRASP, output: String = "Out"): Program =
    val bools = program.boolRules.map(r => r.name.toLowerCase -> r.body).toMap
    val counts = program.countRules.map(r => r.name.toLowerCase -> r.body).toMap
    val b = Builder()
    val done = mutable.HashMap.empty[(Boolean, String), Ex]
    val open = mutable.HashSet.empty[(Boolean, String)]

    def rule(isBool: Boolean, name: String): Ex =
      val key = (isBool, name.toLowerCase)
      done.getOrElse(key, {
        if !open.add(key) then throw Unsupported(s"rule $name depends on itself; no fixed-depth transformer")
        def unknown = throw Unsupported(s"unknown rule $name")
        val value = b.rule(if isBool then bool(bools.getOrElse(key._2, unknown)) else count(counts.getOrElse(key._2, unknown)))
        done(key) = value
        value
      })

    def bool(e: BoolExpr): Ex = e match
      case BoolExprAnd(l, r)            => Ex.and(bool(l), bool(r))
      case BoolExprOr(l, r)             => Ex.or(bool(l), bool(r))
      case BoolExprNot(x)               => Ex.not(bool(x))
      case BoolAtomInitial(c)           => Ex.op("==", b.tokens, Ex.Const(c))
      case BoolAtomPositionPeriod(p, o) =>
        if p <= 0 then Ex.False else Ex.op("==", Ex.op("%", b.indices, Ex.int(p)), Ex.int(o))
      case BoolAtomBoolRule(r)          => rule(true, r)
      case BoolAtomComparison(strict, l, r) => Ex.op(if strict then "<" else "<=", count(l), count(r))
      case BoolAtomEqual(l, r)          => Ex.op("==", count(l), count(r))

    def count(e: CountExpr): Ex = e match
      case c: CountAtomConst             => Ex.int(c.intValue)
      case CountAtomCountRule(r)         => rule(false, r)
      case CountExprConditional(r, t, f) => Ex.cond(rule(true, r), count(t), count(f))
      case CountExprAdd(l, r)            => Ex.op("+", count(l), count(r))
      case CountExprSubtract(l, r)       => Ex.op("-", count(l), count(r))
      case CountExprMin(l, r)            => Ex.op("min", count(l), count(r))
      case CountExprMax(l, r)            => Ex.op("max", count(l), count(r))
      case c: CountAtomCounting =>
        Ast.offsets(c) match
          case None      => b.count(bool(c.boolExpr), 0, None)
          case Some(Nil) => Ex.int(0)
          case Some(ks)  => b.count(bool(c.boolExpr), ks.head, Some(ks.last))

    // The C-RASP semantics rejects the empty word.
    b.program(program.alphabet.toList.sorted(using PyOrdering), rule(true, output), empty = false, "C-RASP")

/** B-RASP to RASP. RASP's selectors can select many positions, so the leftmost
  * or rightmost position is found by counting: number the positions whose
  * score holds from the left; the rightmost one before i is the position with
  * the number of such positions before i, the leftmost one has number 1. The
  * operator is true iff one position has that number and makes the value true.
  * Positions 1..n of B-RASP are the word; BOS (position 0) has no index in
  * Tracr, but its values do not depend on the word and are computed here. */
object FromBrasp:
  /** Largest number of operators that one score may read. */
  val MaxScoreReads = 12

  def translate(program: Brasp.Program): Program =
    Brasp.validate(program)
    val b = Builder()
    val value = mutable.HashMap.empty[String, Ex]
    val bos = Brasp.evaluate(program, Vector.empty).view.mapValues(_.head).toMap

    def ex(e: Expr, i: String => Ex, j: String => Ex): Ex = e match
      case Expr.Const(v)             => Ex.bool(v)
      case Expr.Ref(n, Position.I)   => i(n)
      case Expr.Ref(n, Position.J)   => j(n)
      case Expr.Not(x)               => Ex.not(ex(x, i, j))
      case Expr.And(xs)              => xs.map(ex(_, i, j)).reduceLeft(Ex.and)
      case Expr.Or(xs)               => xs.map(ex(_, i, j)).reduceLeft(Ex.or)
    val atBos = (n: String) => Ex.bool(bos(n))

    def names(e: Expr, p: Position): List[String] = Brasp.refs(e).filter(_.position == p).map(_.name).distinct

    /** The chosen j < i makes `v` true, for a score `s` that no longer reads i. */
    def choose(rightmost: Boolean, s: (String => Ex) => Ex, v: Expr): Ex =
      val hit = s(value)
      val first = ex(v, value, atBos) // the value if BOS is chosen
      val bosHit = s(atBos) == Ex.True
      val atI = Ex.cond(hit, Ex.int(1), Ex.int(0))
      if !rightmost && bosHit then return first
      val number = b.count(hit, 0, None)
      val before =
        if hit == Ex.True then b.indices
        else if hit == Ex.False then Ex.int(0)
        else b.rule(Ex.op("max", Ex.int(0), Ex.op("-", number, atI)))
      val none = Ex.op("==", before, Ex.int(0))
      val reads = names(v, Position.J)
      val found =
        if hit == Ex.False then Ex.False
        else if reads.isEmpty then Ex.and(Ex.not(none), ex(v, value, value))
        else
          val asks = names(v, Position.I)
          // The key of a position whose score fails is the empty tuple.
          val bits = Ex.cond(hit, Ex.tuple(reads.map(value)), Ex.tuple(Nil))
          val packed = Ex.Ref(b.node(bits))
          val empty = Ex.op("==", packed, Ex.tuple(Nil))
          val keys = Ex.cond(empty, Ex.tuple(Nil), Ex.tuple(number :: reads.indices.map(Ex.Item(packed, _)).toList))
          val queries = Ex.tuple(before :: asks.map(value))
          val test = ex(v, n => Ex.Item(Ex.Query, asks.indexOf(n) + 1), n => Ex.Item(Ex.Key, reads.indexOf(n) + 1))
          val wanted = if rightmost then Ex.Item(Ex.Query, 0) else Ex.int(1)
          val predicate = Ex.and(Ex.not(Ex.op("==", Ex.Key, Ex.tuple(Nil))), Ex.and(
            Ex.op("<", Ex.int(0), Ex.Item(Ex.Query, 0)), Ex.and(Ex.op("==", Ex.Item(Ex.Key, 0), wanted), test)))
          if test == Ex.False then Ex.False else Ex.op("<", Ex.int(0), b.width(keys, queries, predicate))
      if bosHit then Ex.or(found, Ex.and(none, first)) else found

    /** Split on what the score reads at i: each case is a score that reads only j. */
    def attention(rightmost: Boolean, s: Expr, v: Expr): Ex =
      val asks = names(s, Position.I)
      val keys = names(s, Position.J)
      if asks.length + keys.length > MaxScoreReads then
        throw Unsupported(s"a score reads ${asks.length + keys.length} operators (at most $MaxScoreReads)")
      def all(n: Int) = (0 until 1 << n).map(m => Vector.tabulate(n)(k => (m >> k & 1) == 1))
      val cases = all(asks.length).groupBy { q =>
        all(keys.length).map(k => ex(s, n => Ex.bool(q(asks.indexOf(n))), n => Ex.bool(k(keys.indexOf(n)))) == Ex.True)
      }
      cases.toList.sortBy(_._2.head.map(x => if x then 1 else 0).mkString).map { (truth, queries) =>
        val mine =
          if cases.size == 1 then Ex.True else b.rule(Ex.In(Ex.tuple(asks.map(value)), queries.toList))
        if !truth.contains(true) then Ex.False
        else
          val score = (j: String => Ex) =>
            if truth.forall(identity) then Ex.True else ex(s, n => Ex.bool(queries.head(asks.indexOf(n))), j)
          b.rule(Ex.and(mine, choose(rightmost, score, v)))
      }.reduceLeft(Ex.or)

    for d <- program.defs do
      value(Brasp.nameOf(d)) = b.rule(d match
        case Def.Bos(_)             => Ex.False
        case Def.Symbol(_, s)       => Ex.op("==", b.tokens, Ex.Const(s))
        case Def.Bool(_, e)         => ex(e, value, value)
        case Def.Rightmost(_, s, v) => attention(true, s, v)
        case Def.Leftmost(_, s, v)  => attention(false, s, v))
    b.program(program.alphabet, value(program.output), bos(program.output), "B-RASP")
