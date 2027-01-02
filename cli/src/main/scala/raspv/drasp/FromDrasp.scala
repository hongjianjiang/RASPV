package raspv.drasp

import scala.collection.mutable
import raspv.crasp.*

/** D-RASP to C-RASP, the converse of FromCrasp, for programs that read neither `pos` nor a selector (every
  * aggregate is uniform), under the rounded semantics with precision p (Huang et al., Theorem 2.1), and, in
  * exact arithmetic (translateExact), for programs whose aggregates may also have Bilinear selectors over
  * categorical queries and keys, as long as only the output reads the aggregates.
  *
  * On the positions of the word (D-RASP positions 1..n, the C-RASP positions 0..n-1) every variable takes
  * finitely many values, so it is a case split: guards, C-RASP Booleans that partition the positions, each
  * with a value. The token gives the letters; an element-wise operation combines the case splits of its
  * inputs. At position i, a coordinate x of the uniform aggregate of y is floor_p(S / (i + 1)) with
  * S = y(0) + y(1) + ... + y(i). For a multiple v of 2^-p, floor_p(a) >= v iff a >= v, and y is a linear
  * form sum_g u_g [g] + u over guards, so x >= v iff
  *   sum_g u_g #g + (u - v) #All + y(0) - v >= 0,
  * a comparison of counts, where #All = i counts the positions of the word so far. The values of x are the
  * multiples of 2^-p between the least and the largest value of y. The values at BOS come from the
  * interpreter on the empty word. The output accepts where o > 1/2. C-RASP rejects the empty word, so
  * whether the D-RASP program accepts it is reported apart.
  *
  * In exact arithmetic, a coordinate x of an aggregate is N(x) / D at a position where the query case Q
  * holds, with N(x) = sum_K W(Q, K) sum_{j <= i, key case K at j} y_j(x) and D = sum_K W(Q, K) #K (BOS
  * included): weighted counts, linear in the counts of guards, where the weights W are the products of
  * the weights of the selectors. A next-symbol output (Program.next) is linear in its inputs: where the
  * aggregates that it reads share their selectors, and so the denominator D, its logit is positive iff
  * the comparison of counts (logit) D > 0 holds. A letter of the word at C-RASP position t must have been
  * allowed at t - 1, which `#<(1)` reads, or at BOS for t = 0. */
object FromDrasp:
  /** The C-RASP program (output rule Out), its text, and whether the D-RASP program accepts the empty word. */
  final case class Result(program: CRASP, text: String, acceptsEmpty: Boolean):
    def rules: Int = program.boolRules.length + program.countRules.length

  /** At most this many values per coordinate of an aggregate. */
  val MaxValues = 1 << 12

  def translate(p: Program, precision: Int): Result = Translation(p, Some(precision)).run()

  /** The translation in exact arithmetic (no rounding). */
  def translateExact(p: Program): Result = Translation(p, None).run()

  /** A guard: true, false, or a C-RASP atom (a letter or a Boolean rule). */
  private enum G:
    case True
    case False
    case Atom(e: BoolExpr)

  private type Cases[A] = List[(G, A)]

  /** sum_g terms(g) [g] + const at one position. */
  private final case class Lin(terms: Map[G, Rat], const: Rat):
    def +(o: Lin): Lin =
      Lin(o.terms.foldLeft(terms)((m, kv) => add(m, kv._1, kv._2)), const + o.const)
    def *(c: Rat): Lin =
      if c.isZero then Lin.Zero else Lin(terms.map((g, a) => g -> a * c), const * c)
    def min: Rat = const + terms.values.filter(_.signum < 0).foldLeft(Rat.Zero)(_ + _)
    def max: Rat = const + terms.values.filter(_.signum > 0).foldLeft(Rat.Zero)(_ + _)

  private object Lin:
    val Zero: Lin = Lin(Map.empty, Rat.Zero)
    def const(c: Rat): Lin = Lin(Map.empty, c)
    def of(g: G, a: Rat): Lin = g match
      case G.True  => const(a)
      case G.False => Zero
      case atom    => if a.isZero then Zero else Lin(Map(atom -> a), Rat.Zero)

  private def add(m: Map[G, Rat], g: G, a: Rat): Map[G, Rat] =
    val s = m.getOrElse(g, Rat.Zero) + a
    if s.isZero then m - g else m.updated(g, s)

  /** sum_g terms(g) #g + const at a position, where #g counts the positions of the word so far where g holds. */
  private final case class Counts(terms: Map[G, Rat], const: Rat):
    def +(o: Counts): Counts =
      Counts(o.terms.foldLeft(terms)((m, kv) => add(m, kv._1, kv._2)), const + o.const)
    def *(c: Rat): Counts =
      if c.isZero then Counts.Zero else Counts(terms.map((g, a) => g -> a * c), const * c)

  private object Counts:
    val Zero: Counts = Counts(Map.empty, Rat.Zero)

  private final class Translation(p: Program, precision: Option[Int]):
    private val alphabet = p.alphabet
    private val bos = Interpreter.run(p, Vector.empty, precision)
    private val boolRules = mutable.ArrayBuffer.empty[BoolRule]
    private val countRules = mutable.ArrayBuffer.empty[CountRule]
    private val byBody = mutable.HashMap.empty[BoolExpr, String]
    private val bodyOf = mutable.HashMap.empty[String, BoolExpr]
    private val taken = mutable.HashSet("out", "all")
    private var counter = 0
    private lazy val all: BoolExpr =
      val a = BoolAtomInitial(alphabet.head)
      boolRules += BoolRule("All", BoolExprOr(a, BoolExprNot(a)))
      BoolAtomBoolRule("All")

    private def fresh(prefix: String): String =
      var n = ""
      while
        counter += 1
        n = s"$prefix$counter"
        taken.contains(n.toLowerCase)
      do ()
      taken += n.toLowerCase
      n

    private def round(x: Rat): Rat = precision.fold(x)(x.floorTo)
    private def ceil(x: Rat): Rat = -round(-x)
    private def step: Rat = Rat.pow2(-precision.getOrElse(throw DraspError("exact arithmetic has no step")))

    // -- guards ------------------------------------------------------------------

    private def rule(body: BoolExpr): G =
      G.Atom(BoolAtomBoolRule(byBody.getOrElseUpdate(body, {
        val n = fresh("B")
        boolRules += BoolRule(n, body)
        bodyOf(n) = body
        n
      })))

    private def atom(g: G): BoolExpr = g match
      case G.Atom(e) => e
      case G.True    => all
      case G.False   => BoolExprNot(all)

    private def not(g: G): G = g match
      case G.True                     => G.False
      case G.False                    => G.True
      case G.Atom(BoolAtomBoolRule(n)) =>
        bodyOf.get(n) match
          case Some(BoolExprNot(e @ (BoolAtomBoolRule(_) | BoolAtomInitial(_)))) => G.Atom(e)
          case _                                                                  => rule(BoolExprNot(atom(g)))
      case G.Atom(e) => rule(BoolExprNot(e))

    /** The guards of the cases of categorical variables (variable, value): two of one variable exclude each other. */
    private val caseOf = mutable.HashMap.empty[G, (String, Int)]

    private def exclusive(xs: List[G]): Boolean =
      xs.flatMap(caseOf.get).groupBy(_._1).exists(_._2.map(_._2).distinct.length > 1)

    private def andAll(gs: Iterable[G]): G =
      val xs = gs.toList.distinct.filter(_ != G.True)
      if xs.contains(G.False) || exclusive(xs) then G.False
      else xs match
        case Nil      => G.True
        case x :: Nil => x
        case x :: ys  => rule(ys.foldLeft(atom(x))((l, y) => BoolExprAnd(l, atom(y))))

    private def orAll(gs: Iterable[G]): G =
      val xs = gs.toList.distinct.filter(_ != G.False)
      if xs.contains(G.True) then G.True
      else xs match
        case Nil      => G.False
        case x :: Nil => x
        case x :: ys  => rule(ys.foldLeft(atom(x))((l, y) => BoolExprOr(l, atom(y))))

    private def and(a: G, b: G): G = andAll(List(a, b))

    // -- comparisons of counts -----------------------------------------------------

    private val powers = mutable.HashMap.empty[(BoolExpr, Int), String]

    /** 2^b times the count of an atom, as a count rule. */
    private def power(e: BoolExpr, b: Int): String =
      powers.getOrElseUpdate((e, b), {
        val body = if b == 0 then CountAtomCounting(e) else
          val half = CountAtomCountRule(power(e, b - 1))
          CountExprAdd(half, half)
        val n = fresh("K")
        countRules += CountRule(n, body)
        n
      })

    /** k #e for k >= 1. */
    private def times(k: BigInt, e: BoolExpr): CountExpr =
      if k <= 4 then List.fill(k.toInt)(CountAtomCounting(e): CountExpr).reduceLeft(CountExprAdd(_, _))
      else (0 until k.bitLength).filter(k.testBit).map(b => CountAtomCountRule(power(e, b)): CountExpr)
        .reduceLeft(CountExprAdd(_, _))

    private def lcm(a: BigInt, b: BigInt): BigInt = a / a.gcd(b) * b

    /** sum_g a_g #g + k >= 0, where #True counts the positions so far. */
    private def nonnegative(terms: Map[G, Rat], k: Rat): G = compare(terms, k, strict = false)

    /** sum_g a_g #g + k > 0. */
    private def positive(c: Counts): G = compare(c.terms, c.const, strict = true)

    private def compare(terms: Map[G, Rat], k: Rat, strict: Boolean): G =
      val ts = terms.filter((g, a) => g != G.False && !a.isZero)
      val scale = ts.values.foldLeft(k.den)((d, a) => lcm(d, a.den))
      val ints = ts.toList.map((g, a) => (atom(g), a.num * (scale / a.den)))
      // Over the integers, x > 0 iff x - 1 >= 0.
      val c = k.num * (scale / k.den) - (if strict then 1 else 0)
      val pos = ints.filter(_._2.signum > 0)
      val neg = ints.filter(_._2.signum < 0)
      if neg.isEmpty && c.signum >= 0 then G.True
      else if pos.isEmpty && c.signum < 0 then G.False
      else
        def side(xs: List[(BoolExpr, BigInt)], k: BigInt): CountExpr =
          val parts = xs.map((e, a) => times(a.abs, e)) ++ (if k.signum > 0 then List(CountAtomConst(k.toString)) else Nil)
          if parts.isEmpty then CountAtomConst("0") else parts.reduceLeft(CountExprAdd(_, _))
        rule(BoolAtomComparison(false, side(neg, -c), side(pos, c)))

    // -- variables ---------------------------------------------------------------

    private sealed trait V:
      def bosCoord(r: Int): Rat

    private final class CatV(val name: String, val cases: Cases[Int]) extends V:
      for (g, k) <- cases if g != G.True do caseOf.getOrElseUpdate(g, (name, k))
      def is(k: Int): G = cases.collectFirst { case (g, v) if v == k => g }.getOrElse(G.False)
      def bosIndex: Int = Interpreter.index(bos.at(name, 0))
      def bosCoord(r: Int): Rat = if bosIndex == r then Rat.One else Rat.Zero

    private abstract class NumV(val name: String) extends V:
      private val casesMemo = mutable.HashMap.empty[Int, Cases[Rat]]
      private val linMemo = mutable.HashMap.empty[Int, Lin]
      def cases(r: Int): Cases[Rat] = casesMemo.getOrElseUpdate(r, computeCases(r))
      def lin(r: Int): Lin = linMemo.getOrElseUpdate(r, computeLin(r))
      protected def computeCases(r: Int): Cases[Rat]
      protected def computeLin(r: Int): Lin =
        cases(r).foldLeft(Lin.Zero)((l, c) => l + Lin.of(c._1, c._2))
      /** [coordinate r >= c]. */
      def ge(r: Int, c: Rat): G = orAll(cases(r).collect { case (g, v) if v >= c => g })
      def bosCoord(r: Int): Rat = Interpreter.coord(bos.at(name, 0), r)

    private enum Src:
      case Expr(e: NExpr)
      case CopyCat(v: CatV, k: Int)
      case CopyNum(v: NumV, r: Int)

    private final class ElementV(name: String, coords: IndexedSeq[Src]) extends NumV(name):
      protected def computeCases(r: Int): Cases[Rat] = coords(r) match
        case Src.Expr(e)       => merge(casesN(e).map((g, u) => (g, round(u))))
        case Src.CopyCat(v, k) => merge(List((v.is(k), Rat.One), (not(v.is(k)), Rat.Zero)))
        case Src.CopyNum(v, s) => v.cases(s)
      override protected def computeLin(r: Int): Lin = coords(r) match
        case Src.Expr(e) =>
          val l = linN(e)
          // The sum of any subset of multiples of 2^-p is one: rounding changes nothing.
          if (l.const :: l.terms.values.toList).forall(x => round(x) == x) then l else super.computeLin(r)
        case Src.CopyCat(v, k) => Lin.of(v.is(k), Rat.One)
        case Src.CopyNum(v, s) => v.lin(s)
      override def ge(r: Int, c: Rat): G = coords(r) match
        case Src.CopyNum(v, s) => v.ge(s, c)
        case _                 => super.ge(r, c)

    /** A uniform aggregate of y. */
    private final class AggregateV(name: String, y: V) extends NumV(name):
      private val geMemo = mutable.HashMap.empty[(Int, Rat), G]
      private def ylin(r: Int): Lin = y match
        case c: CatV   => Lin.of(c.is(r), Rat.One)
        case n: NumV   => n.lin(r)
        case x: RatioV => ratioRead(x)
      override def ge(r: Int, c: Rat): G =
        val v = ceil(c)
        geMemo.getOrElseUpdate((r, v), {
          val l = ylin(r)
          nonnegative(add(l.terms, G.True, l.const - v), y.bosCoord(r) - v)
        })
      protected def computeCases(r: Int): Cases[Rat] =
        val l = ylin(r)
        val b = y.bosCoord(r)
        val lo = round(if l.min < b then l.min else b)
        val hi = round(if l.max > b then l.max else b)
        val n = ((hi - lo) / step).toIntExact + 1
        if n > MaxValues then
          throw Unsupported(s"$name: coordinate $r takes $n values at precision $precision (at most $MaxValues)")
        val values = (0 until n).map(k => lo + step * Rat.int(k))
        values.indices.toList.map { k =>
          val above = if k == 0 then G.True else ge(r, values(k))
          (if k == n - 1 then above else and(above, not(ge(r, values(k + 1)))), values(k))
        }.filter(_._1 != G.False)

    /** The aggregate at positions where `guard` (the query case) holds: coordinate x is num(x) / den. */
    private final case class Fraction(guard: G, num: IndexedSeq[Counts], den: Counts)

    /** An aggregate in exact arithmetic, by query case; `selectors` determine the denominators. */
    private final class RatioV(val name: String, val selectors: List[String], val fractions: List[Fraction])
        extends V:
      def bosCoord(r: Int): Rat = Interpreter.coord(bos.at(name, 0), r)

    private val vars = mutable.HashMap.empty[String, V]
    private val selects = mutable.HashMap.empty[String, Op.Select]

    private def ratioRead(v: RatioV): Nothing =
      throw Unsupported(s"${v.name}: in exact arithmetic only the output may read an aggregate")

    /** The case splits of the joint values of categorical variables. */
    private def joint(vs: List[CatV]): Cases[List[Int]] =
      vs.foldLeft(List((G.True, List.empty[Int])): Cases[List[Int]]) { (acc, v) =>
        for (g, ks) <- acc; (h, k) <- v.cases; gh = and(g, h) if gh != G.False yield (gh, ks :+ k)
      }

    /** The aggregate of y with Bilinear selectors (none: uniform) in exact arithmetic. */
    private def ratio(name: String, sels: List[Op.Select], y: V): RatioV =
      val bil = sels.map { s =>
        s.logits match
          case b: Logits.Bilinear => b
          case _ => throw Unsupported(s"$name: exact arithmetic covers uniform and Bilinear selectors only")
      }
      def catVar(s: Op.Select, v: String): CatV = vars(v) match
        case c: CatV => c
        case _ => throw Unsupported(s"${s.name}: '$v' is numerical; exact arithmetic needs categorical queries and keys")
      val withQuery = sels.indices.filter(k => bil(k).matrix.isDefined).toList
      val queries = withQuery.map(k => catVar(sels(k), sels(k).query))
      val keys = sels.map(s => catVar(s, s.key))
      val dims = sels.map(s => p.kinds(s.key).dim)
      val qdims = withQuery.map(k => p.kinds(sels(k).query).dim)
      val keyBos = keys.map(k => Interpreter.index(bos.at(k.name, 0)))
      def weight(q: List[Int], k: List[Int]): Rat =
        val qOf = withQuery.zip(q).toMap
        sels.indices.foldLeft(Rat.One) { (w, s) =>
          val query = qOf.get(s).fold(Interpreter.Cat(0, 1): Interpreter.Value)(v =>
            Interpreter.Cat(v, qdims(withQuery.indexOf(s))))
          w * Rat.exp(Interpreter.bilinearLogit(bil(s), query, Interpreter.Cat(k(s), dims(s))), bil(s).digits)
        }
      val dim = p.kinds(name).dim
      val ys: IndexedSeq[Lin] = (0 until dim).map(x => y match
        case c: CatV   => Lin.of(c.is(x), Rat.One)
        case n: NumV   => n.lin(x)
        case r: RatioV => ratioRead(r))
      val keyCases = joint(keys)
      val fractions = joint(queries).map { (g, q) =>
        val terms = keyCases.map((h, k) => (h, weight(q, k)))
        val wBos = weight(q, keyBos)
        val den = terms.foldLeft(Counts(Map.empty, wBos))((c, t) => c + Counts(Map(t._1 -> t._2), Rat.Zero))
        val num = (0 until dim).map { x =>
          val counts = for (h, w) <- terms yield
            val l = ys(x)
            val parts = l.terms.toList.map((g2, a) => (and(h, g2), a * w)) :+ ((h, l.const * w))
            Counts(parts.filter(_._1 != G.False).foldLeft(Map.empty[G, Rat])((m, t) => add(m, t._1, t._2)), Rat.Zero)
          counts.foldLeft(Counts(Map.empty, wBos * y.bosCoord(x)))(_ + _)
        }
        Fraction(g, num, den)
      }
      RatioV(name, sels.map(_.name), fractions)

    /** [logit > 0] of the next-symbol output in column `column`. */
    private def allowed(nx: NextSymbol, column: Int): G =
      val (ratios, finite) = nx.terms.partition(t => vars(t.input).isInstanceOf[RatioV])
      val finiteExpr = NExpr.Sum(NExpr.Const(nx.bias(column)) :: finite.flatMap { t =>
        vars(t.input) match
          case c: CatV =>
            t.matrix.indices.toList.map(k => NExpr.Scale(t.matrix(k)(column), NExpr.Ind(BExpr.Is(t.input, k))))
          case _ => t.matrix.indices.toList.map(x => NExpr.Scale(t.matrix(x)(column), NExpr.Coord(t.input, x)))
      })
      val values = casesN(finiteExpr)
      if ratios.isEmpty then orAll(values.collect { case (g, c) if c.signum > 0 => g })
      else
        val rs = ratios.map(t => (vars(t.input).asInstanceOf[RatioV], t.matrix))
        val sels = rs.head._1.selectors
        if rs.exists(_._1.selectors != sels) then
          throw Unsupported(s"the output reads aggregates with different selectors (${rs.map(_._1.name).mkString(", ")}); " +
            "exact arithmetic needs one denominator")
        val byCase = rs.head._1.fractions.indices.toList.map { f =>
          val fr = rs.map(_._1.fractions(f))
          val guard = fr.head.guard
          if fr.exists(_.guard != guard) then throw DraspError("aggregates with the same selectors split differently")
          val num = rs.zip(fr).foldLeft(Counts.Zero) { case (acc, ((_, m), x)) =>
            m.indices.foldLeft(acc)((a, r) => a + x.num(r) * m(r)(column))
          }
          (guard, num, fr.head.den)
        }
        orAll(for (g, num, den) <- byCase; (h, c) <- values yield and(and(g, h), positive(num + den * c)))

    /** The C-RASP rules of acceptance by next-symbol prediction. */
    private def nextSymbolOutput(nx: NextSymbol): G =
      val symbols = alphabet :+ nx.end
      val allow = symbols.map(s => s -> allowed(nx, nx.column(s))).toMap
      val atBos = bos.allowed(0).toSet
      def letter(s: String): G = G.Atom(BoolAtomInitial(s))
      // #All <= 1: the first position of the word, whose letter must be allowed at BOS.
      val first = nonnegative(Map(G.True -> -Rat.One), Rat.One)
      def previous(g: G): G = g match
        case G.True | G.False => g
        case G.Atom(e) =>
          rule(BoolAtomComparison(false, CountAtomConst("1"), CountAtomCounting(e, Some(1), None)))
      val badFirst = orAll(alphabet.filterNot(atBos).map(letter))
      val badLater = orAll(alphabet.map(s => and(letter(s), not(previous(allow(s))))))
      val bad = orAll(List(and(first, badFirst), and(not(first), badLater)))
      and(allow(nx.end), nonnegative(Map(bad -> -Rat.One), Rat.Zero))

    private def merge[A](cs: Iterable[(G, A)]): Cases[A] =
      val byValue = mutable.LinkedHashMap.empty[A, mutable.ArrayBuffer[G]]
      for (g, v) <- cs if g != G.False do byValue.getOrElseUpdate(v, mutable.ArrayBuffer.empty) += g
      byValue.toList.map((v, gs) => (orAll(gs), v)).filter(_._1 != G.False)

    private def coordCases(v: V, r: Int): Cases[Rat] = v match
      case c: CatV   => merge(List((c.is(r), Rat.One), (not(c.is(r)), Rat.Zero)))
      case n: NumV   => n.cases(r)
      case x: RatioV => ratioRead(x)

    private def coordLin(v: V, r: Int): Lin = v match
      case c: CatV   => Lin.of(c.is(r), Rat.One)
      case n: NumV   => n.lin(r)
      case x: RatioV => ratioRead(x)

    private def cat(name: String): CatV = vars(name) match
      case c: CatV => c
      case _       => throw DraspError(s"$name is not categorical")

    private def casesN(e: NExpr): Cases[Rat] = e match
      case NExpr.Const(x)    => List((G.True, x))
      case NExpr.Coord(v, r) => coordCases(vars(v), r)
      case NExpr.CoordAt(v, base, i) =>
        merge(casesN(i).flatMap((g, k) => coordCases(vars(v), base + k.toIntExact).map((h, u) => (and(g, h), u))))
      case NExpr.Index(v) => cat(v).cases.map((g, k) => (g, Rat.int(k)))
      case NExpr.Sum(ts) =>
        ts.map(casesN).foldLeft(List((G.True, Rat.Zero)): Cases[Rat]) { (acc, cs) =>
          merge(for (g, a) <- acc; (h, b) <- cs yield (and(g, h), a + b))
        }
      case NExpr.Scale(f, x) => merge(casesN(x).map((g, u) => (g, f * u)))
      case NExpr.Ind(b) =>
        val g = guard(b)
        merge(List((g, Rat.One), (not(g), Rat.Zero)))

    private def linN(e: NExpr): Lin = e match
      case NExpr.Const(x)    => Lin.const(x)
      case NExpr.Coord(v, r) => coordLin(vars(v), r)
      case NExpr.CoordAt(v, base, i) =>
        casesN(i).foldLeft(Lin.Zero) { case (acc, (g, k)) =>
          val l = coordLin(vars(v), base + k.toIntExact)
          l.terms.foldLeft(acc + Lin.of(g, l.const))((a, t) => a + Lin.of(and(g, t._1), t._2))
        }
      case NExpr.Index(v)    => cat(v).cases.foldLeft(Lin.Zero)((a, c) => a + Lin.of(c._1, Rat.int(c._2)))
      case NExpr.Sum(ts)     => ts.foldLeft(Lin.Zero)((a, t) => a + linN(t))
      case NExpr.Scale(f, x) => linN(x) * f
      case NExpr.Ind(b)      => Lin.of(guard(b), Rat.One)

    private def guard(b: BExpr): G = b match
      case BExpr.Const(x) => if x then G.True else G.False
      case BExpr.Is(v, k) => cat(v).is(k)
      case BExpr.Bit(v) => vars(v) match
        case c: CatV   => c.is(0)
        case n: NumV   => n.ge(0, Rat.Half)
        case x: RatioV => ratioRead(x)
      case BExpr.Ge(NExpr.Coord(v, r), NExpr.Const(c)) if vars(v).isInstanceOf[NumV] =>
        vars(v).asInstanceOf[NumV].ge(r, c)
      case BExpr.Ge(l, r) =>
        orAll(casesN(NExpr.Sum(List(l, NExpr.Scale(-Rat.One, r)))).collect { case (g, d) if d.signum >= 0 => g })
      case BExpr.Eq(l, r) =>
        orAll(casesN(NExpr.Sum(List(l, NExpr.Scale(-Rat.One, r)))).collect { case (g, d) if d.isZero => g })
      case BExpr.Mod(x, m, res) =>
        orAll(casesN(x).collect { case (g, k) if Math.floorMod(k.toIntExact, m) == res => g })
      case BExpr.Not(x)   => not(guard(x))
      case BExpr.And(xs)  => andAll(xs.map(guard))
      case BExpr.Or(xs)   => orAll(xs.map(guard))

    // -- the program -------------------------------------------------------------

    def run(): Result =
      if p.symbols.isDefined then throw Unsupported("the program gives a symbol at every position; it does not accept words")
      if p.readsPos then throw Unsupported("the program reads pos; the translation covers programs without pos")
      for a <- alphabet if !a.matches("[a-z][a-z0-9_]*") do
        throw Unsupported(s"the letter '$a' is no C-RASP name (lowercase letters, digits and underscores)")
      val kinds = p.kinds
      vars(Program.Token) = CatV(Program.Token,
        alphabet.indices.toList.map(k => (G.Atom(BoolAtomInitial(alphabet(k))), k + 1)))
      for op <- p.evaluated do
        op match
          case Op.ElementWise(name, _, Output.OneHot(size, index)) =>
            val cs = merge(casesN(index).map { (g, k) =>
              val i = k.toIntExact
              if i < 0 || i >= size then throw DraspError(s"$name: value $i is out of range")
              (g, i)
            })
            vars(name) = CatV(name, cs)
          case Op.ElementWise(name, _, Output.Numerical(parts)) =>
            val coords = parts.flatMap {
              case Part.Scalar(e) => List(Src.Expr(e))
              case Part.Copy(v) => vars(v) match
                case c: CatV   => (0 until kinds(v).dim).map(Src.CopyCat(c, _))
                case n: NumV   => (0 until kinds(v).dim).map(Src.CopyNum(n, _))
                case x: RatioV => ratioRead(x)
            }.toIndexedSeq
            vars(name) = ElementV(name, coords)
          case s @ Op.Select(name, _, _, logits) =>
            if precision.isDefined || !logits.isInstanceOf[Logits.Bilinear] then
              throw Unsupported(s"$name: the translation covers uniform aggregates only, without selectors, except " +
                "for Bilinear selectors in exact arithmetic")
            selects(name) = s
          case Op.Aggregate(name, sels, v) =>
            if precision.isEmpty then vars(name) = ratio(name, sels.map(selects), vars(v))
            else
              if sels.nonEmpty then throw Unsupported(s"$name: the translation covers uniform aggregates only")
              vars(name) = AggregateV(name, vars(v))
      val accept = p.next match
        case Some(nx) => nextSymbolOutput(nx)
        // The output accepts where o > 1/2, that is o >= the least multiple of 2^-p above 1/2.
        case None => vars(p.output) match
          case c: CatV => c.is(0)
          case n: NumV =>
            if precision.isEmpty then orAll(n.cases(0).collect { case (g, v) if v > Rat.Half => g })
            else n.ge(0, round(Rat.Half) + step)
          case r: RatioV =>
            orAll(r.fractions.map(f => and(f.guard, positive(f.num(0) + f.den * -Rat.Half))))
      val out = accept match
        case G.Atom(e) => e
        case G.True    => all
        case G.False   => BoolExprNot(all)
      boolRules += BoolRule("Out", out)
      val (bs, cs) = reachable(boolRules.toList, countRules.toList)
      val text = show(alphabet, bs, cs)
      Result(Parser.parse(text), text, bos.accepts)

  /** The rules that Out reads, in their order. */
  private def reachable(bools: List[BoolRule], counts: List[CountRule]): (List[BoolRule], List[CountRule]) =
    val boolBody = bools.map(r => r.name -> (r.body: Syntax)).toMap
    val countBody = counts.map(r => r.name -> (r.body: Syntax)).toMap
    val seen = mutable.HashSet.empty[String]
    val stack = mutable.Stack("Out")
    def refs(e: Syntax): List[String] = e match
      case BoolAtomBoolRule(n)   => List(n)
      case CountAtomCountRule(n) => List(n)
      case _                     => Ast.children(e).flatMap(refs)
    while stack.nonEmpty do
      val n = stack.pop()
      if seen.add(n) then boolBody.get(n).orElse(countBody.get(n)).foreach(b => refs(b).foreach(stack.push))
    (bools.filter(r => seen(r.name)), counts.filter(r => seen(r.name)))

  // -- printing ------------------------------------------------------------------

  def show(alphabet: List[String], bools: List[BoolRule], counts: List[CountRule]): String =
    val sb = StringBuilder()
    sb ++= "ALPHABET: " ++= alphabet.mkString(" ") ++= "\n\n"
    bools.foreach(r => sb ++= s"${r.name} = ${showB(r.body, top = true)}\n")
    if counts.nonEmpty then sb ++= "\n"
    counts.foreach(r => sb ++= s"${r.name} = ${showC(r.body, top = true)}\n")
    sb.toString

  private def showB(e: BoolExpr, top: Boolean = false): String = e match
    case BoolAtomBoolRule(n) => n
    case BoolAtomInitial(c)  => c
    case BoolExprNot(x)      => "!" + showB(x)
    case BoolExprAnd(l, r)   => wrap(s"${showB(l)} & ${showB(r)}", top)
    case BoolExprOr(l, r)    => wrap(s"${showB(l)} | ${showB(r)}", top)
    case BoolAtomComparison(strict, l, r) =>
      wrap(s"${showC(l, top = true)} ${if strict then "<" else "<="} ${showC(r, top = true)}", top)
    case BoolAtomEqual(l, r) => wrap(s"${showC(l, top = true)} = ${showC(r, top = true)}", top)
    case other               => throw DraspError(s"cannot print $other")

  private def showC(e: CountExpr, top: Boolean = false): String = e match
    case CountAtomCounting(b, start, end) =>
      val window = (start, end) match
        case (None, _)          => "#"
        case (Some(k), None)    => s"#<($k) "
        case (Some(k), Some(e)) => s"#<($k,$e) "
      window + (b match
        case BoolAtomBoolRule(_) | BoolAtomInitial(_) => showB(b)
        case _                                        => "(" + showB(b, top = true) + ")")
    case CountAtomConst(v)        => v
    case CountAtomCountRule(n)    => n
    case CountExprAdd(l, r)       => wrap(s"${showC(l)} + ${showC(r)}", top)
    case CountExprSubtract(l, r)  => wrap(s"${showC(l)} - ${showC(r)}", top)
    case other                    => throw DraspError(s"cannot print $other")

  private def wrap(s: String, top: Boolean): String = if top then s else "(" + s + ")"
