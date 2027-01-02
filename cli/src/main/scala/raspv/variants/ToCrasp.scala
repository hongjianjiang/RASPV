package raspv.variants

import java.util.IdentityHashMap
import scala.collection.mutable
import raspv.crasp.*

/** Core programs to C-RASP.
  *
  * A vector with finitely many values becomes one Boolean per value; a count
  * becomes a linear combination of C-RASP counters. Attention to one position
  * becomes a Boolean that remembers the value seen there: P holds at i if it is
  * set at i, or held at i - 1 and is not overwritten at i. C-RASP writes this
  * as P = Set | !Reset & 1 <= Q with Q = #<(1) P. */
final class ToCrasp(p: Program):
  import Vec.*
  import Values.num

  // -- Boolean and counter terms, shared by structure ------------------------------

  private sealed trait B
  private case object True extends B
  private case object False extends B
  private final case class Letter(c: String) extends B
  /** The number of earlier letters is o modulo m. */
  private final case class Mod(m: Int, o: Int) extends B
  private final case class NotB(x: Int) extends B
  private final case class AndB(xs: Set[Int]) extends B
  private final case class OrB(xs: Set[Int]) extends B
  /** lin <= 0, or lin = 0. */
  private final case class Cmp(lin: Lin, equal: Boolean) extends B
  /** set(i) | !reset(i) & latch(i - 1); false before the word. */
  private final case class Latch(set: Int, reset: Int) extends B
  /** x(i - k); false before the word. */
  private final case class Back(x: Int, k: Int) extends B
  /** here(i), and this match is chosen before the last earlier one: see Race. */
  private final case class Own(here: Int, bos: Boolean) extends B

  private sealed trait Atom
  /** The number of positions j <= i of the word (without BOS) where x holds. */
  private final case class Count(x: Int) extends Atom
  /** The same for the positions i - to .. i - from. */
  private final case class Window(x: Int, from: Int, to: Int) extends Atom
  /** conditionals(i): numbered, since a program may share them in exponentially many paths. */
  private final case class Ite(i: Int) extends Atom

  private final case class Lin(terms: Map[Atom, Long], const: Long):
    def +(o: Lin): Lin = Lin(
      (terms.keySet ++ o.terms.keySet).iterator
        .map(a => a -> Math.addExact(terms.getOrElse(a, 0L), o.terms.getOrElse(a, 0L))).filter(_._2 != 0).toMap,
      Math.addExact(const, o.const))
    def *(k: Long): Lin =
      if k == 0 then Lin(Map.empty, 0)
      else Lin(terms.map((a, c) => a -> Math.multiplyExact(c, k)), Math.multiplyExact(const, k))
    def -(o: Lin): Lin = this + o * -1

  private val nodes = mutable.ArrayBuffer.empty[B]
  private val index = mutable.HashMap.empty[B, Int]
  private def node(b: B): Int = index.getOrElseUpdate(b, { nodes += b; nodes.length - 1 })
  private val T = node(True)
  private val F = node(False)

  private def not(x: Int): Int =
    if x == T then F else if x == F then T
    else nodes(x) match
      case NotB(y) => y
      case _       => node(NotB(x))
  private def and(xs: Iterable[Int]): Int =
    val s = xs.toSet - T
    if s(F) || s.exists(x => s(not(x))) then F else if s.isEmpty then T else if s.size == 1 then s.head
    else node(AndB(s))
  private def and(x: Int, y: Int): Int = and(List(x, y))
  private def or(xs: Iterable[Int]): Int =
    val s = xs.toSet - F
    if s(T) || s.exists(x => s(not(x))) then T else if s.isEmpty then F else if s.size == 1 then s.head
    else node(OrB(s))
  private def or(x: Int, y: Int): Int = or(List(x, y))

  private def lin(c: Long): Lin = Lin(Map.empty, c)
  private def count(x: Int): Lin = if x == F then lin(0) else Lin(Map(Count(x) -> 1L), 0)
  private def window(x: Int, from: Int, to: Int): Lin =
    if x == F then lin(0) else Lin(Map(Window(x, from, to) -> 1L), 0)
  private val conditionals = mutable.ArrayBuffer.empty[(Int, Lin, Lin)]
  private val conditionalIndex = mutable.HashMap.empty[(Int, Lin, Lin), Int]
  private val conditionalBounds = mutable.HashMap.empty[Int, (Option[Long], Option[Long])]
  private def Conditional(c: Int, yes: Lin, no: Lin): Atom =
    Ite(conditionalIndex.getOrElseUpdate((c, yes, no), { conditionals += ((c, yes, no)); conditionals.length - 1 }))
  private def ite(c: Int, yes: Lin, no: Lin): Lin =
    if c == T || yes == no then yes else if c == F then no
    else no + (if (yes - no).terms.isEmpty && (yes - no).const < 0 then Lin(Map(Conditional(c, lin(-(yes - no).const), lin(0)) -> -1L), 0)
      else Lin(Map(Conditional(c, yes - no, lin(0)) -> 1L), 0))

  /** Bounds that hold at every position of every word. */
  private def bounds(l: Lin): (Option[Long], Option[Long]) =
    def atom(a: Atom): (Option[Long], Option[Long]) = a match
      case Count(_)            => (Some(0L), p.maxLength.map(_.toLong))
      case Window(_, from, to) => (Some(0L), Some((to - from + 1).toLong))
      case Ite(i)              => conditionalBounds.getOrElseUpdate(i, {
        val (_, y, n) = conditionals(i)
        val (a, b) = (bounds(y), bounds(n))
        (for x <- a._1; z <- b._1 yield x min z, for x <- a._2; z <- b._2 yield x max z) })
    l.terms.foldLeft((Option(l.const), Option(l.const))) { case ((lo, hi), (a, c)) =>
      val (x, y) = atom(a)
      val (u, v) = if c > 0 then (x, y) else (y, x)
      // A bound that does not fit in 64 bits is no bound.
      def step(s: Long, t: Long) = try Some(Math.addExact(s, Math.multiplyExact(c, t))) catch case _: ArithmeticException => None
      (for s <- lo; t <- u; r <- step(s, t) yield r, for s <- hi; t <- v; r <- step(s, t) yield r)
    }

  private def cmp(l: Lin, equal: Boolean): Int =
    // Bounds that use maxLength are only sound on words that the program reads, and longer
    // words are rejected at the end, whatever this node says about them.
    val (lo, hi) = bounds(l)
    if equal then
      if lo.exists(_ > 0) || hi.exists(_ < 0) then F
      else if lo.contains(0L) && hi.contains(0L) then T
      else node(Cmp(l, true))
    else if lo.exists(_ > 0) then F
    else if hi.exists(_ <= 0) then T
    else node(Cmp(l, false))

  /** latch with a start value: set(i) | !reset(i) & latch(i - 1), latch(-1) = init. */
  private def latch(set: Int, reset: Int, init: Boolean): Int =
    if init then not(latch(and(not(set), reset), set, false)) // the complement starts false
    else if set == F || set == T then set
    else if reset == T then set
    else node(Latch(set, reset))

  private def back(x: Int, k: Int, init: Boolean): Int =
    if k == 0 then x else if init then not(back(not(x), k, false))
    else if x == F then F else node(Back(x, k))

  // -- vectors -------------------------------------------------------------------------

  private val hasBos = p.bos.isDefined
  private val bosRun = p.bos.map(_ => Interpreter(p).run(Nil))
  /** The value at BOS, which does not depend on the word. */
  private def atBos(v: Vec): Option[Value] = bosRun.map(_.at(v, 0))

  /** Position in the core program of the current letter. */
  private val position: Lin = count(T) + lin(if hasBos then 0 else -1)

  private def isNumeric(v: Vec): Boolean = v match
    case _: Pos | _: Linear | _: Sum | _: IfV => true
    case _                                    => false

  private val finMemo = IdentityHashMap[Vec, Map[Value, Int]]()
  private val linMemo = IdentityHashMap[Vec, Lin]()

  private val MaxValues = 5000
  private val MaxTuples = Cuts.MaxTuples

  /** For every possible value, the Boolean "the vector has this value here". */
  private def fin(v: Vec): Map[Value, Int] =
    val known = finMemo.get(v)
    if known != null then known
    else
      val r = (if isNumeric(v) then finNumeric(v) else finCompute(v)).filter(_._2 != F)
      finMemo.put(v, r)
      r

  private val rangeMemo = IdentityHashMap[Vec, Array[(Long, Long)]]()

  /** With a length bound: the least and largest value of a number at each position. */
  private def ranges(v: Vec, positions: Int): Array[(Long, Long)] =
    val known = rangeMemo.get(v)
    if known != null then known
    else
      def scale(r: (Long, Long), c: Long) = if c >= 0 then (r._1 * c, r._2 * c) else (r._2 * c, r._1 * c)
      val r: Array[(Long, Long)] = v match
        case _: Pos    => Array.tabulate(positions)(i => (i.toLong, i.toLong))
        case l: Linear =>
          l.terms.foldLeft(Array.fill(positions)((l.const, l.const))) { case (acc, (c, x)) =>
            acc.zip(ranges(x, positions)).map { case (a, y) => val z = scale(y, c); (a._1 + z._1, a._2 + z._2) }
          }
        case c: IfV    => ranges(c.yes, positions).zip(ranges(c.no, positions)).map((a, b) => (a._1 min b._1, a._2 max b._2))
        case s: Sum    =>
          // Any set of positions j <= i may be selected.
          ranges(s.value, positions).scanLeft((0L, 0L))((a, x) => (a._1 + (x._1 min 0), a._2 + (x._2 max 0))).tail
        case _         =>
          val xs = (fin(v).keySet ++ atBos(v)).map(num)
          Array.fill(positions)((xs.min, xs.max))
      rangeMemo.put(v, r)
      r

  /** Bounds of a number over all positions of the words that the program reads. */
  private def bounds(v: Vec, l: Lin): (Option[Long], Option[Long]) =
    val (lo, hi) = bounds(l)
    p.maxLength match
      case None    => (lo, hi)
      case Some(n) =>
        val r = ranges(v, if hasBos then n + 1 else n)
        (Some(lo.fold(r.map(_._1).min)(_ max r.map(_._1).min)), Some(hi.fold(r.map(_._2).max)(_ min r.map(_._2).max)))

  /** In a program for words of every length: a number with unboundedly many values, or too many for a Boolean each. */
  private def unbounded(v: Vec): Boolean = p.maxLength.isEmpty && isNumeric(v) && (bounds(v, linear(v)) match
    case (Some(lo), Some(hi)) => hi - lo >= MaxValues
    case _                    => true)

  /** The arguments of f, with a finite vector in place of each unbounded number that f only compares with constants:
    * the integers fall into finitely many parts on which f does not change, and the vector has one number of each
    * part as its values. `bos`: f also reads the values at BOS. */
  private def grouped(args: List[Vec], f: AnyRef, call: List[Value] => Any, bos: Int => Boolean): List[Vec] = f match
    case c: Cutting if args.exists(unbounded) =>
      val known = args.zipWithIndex.map((a, i) =>
        Option.when(!unbounded(a))((fin(a).keySet ++ (if bos(i) then atBos(a) else None)).toList))
      val cuts = c.cuts(known)
      def result(xs: List[Value]): Any = try call(xs) catch case _: VariantError => None
      // Neighbouring parts with the same results for all values of the other arguments become one.
      val parts = args.indices.foldLeft(args.indices.toList.map(i => if known(i).isDefined then Nil else Cuts.parts(cuts(i)))) { (now, i) =>
        if known(i).isDefined then now
        else
          val others = args.indices.toList.filter(_ != i)
            .map(j => known(j).getOrElse(now(j).map(Cuts.sample))).foldLeft(List(List.empty[Value]))((rows, xs) => rows.flatMap(r => xs.map(r :+ _)))
          def row(p: Cuts.Part) = others.map { r => val (a, b) = r.splitAt(i); result(a ++ (Cuts.sample(p) :: b)) }
          val merged = now(i).map(p => p -> row(p)).foldLeft(List.empty[(Cuts.Part, List[Any])]) {
            case ((p, r) :: rest, (q, s)) if r == s => ((p._1, q._2), r) :: rest
            case (ps, q)                            => q :: ps }
          now.updated(i, merged.reverse.map(_._1))
      }
      args.zip(parts).map { (a, ps) =>
        if ps.isEmpty then a
        else
          val l = linear(a)
          val g = MapV(List(a), xs => Cuts.sample(ps.find(Cuts.contains(_, num(xs.head))).get))
          if a.isInstanceOf[Pos] then groupedPositions.put(g, ps)
          finMemo.put(g, ps.map { p =>
            (Cuts.sample(p): Value) -> (if p._1.isDefined && p._1 == p._2 then cmp(l - lin(p._1.get), true)
              else and(p._1.fold(T)(lo => not(cmp(l - lin(lo - 1), false))), p._2.fold(T)(hi => cmp(l - lin(hi), false))))
          }.toMap.filter(_._2 != F))
          g
      }
    case _ => args

  /** The parts of the integers that a vector from `grouped` tells apart, if it groups the positions. */
  private val groupedPositions = IdentityHashMap[Vec, List[Cuts.Part]]()

  /** The key and the query of a selector, as `grouped` gives them. */
  private def groupedSelector(key: Vec, query: Vec, pred: Pred): (Vec, Vec) =
    grouped(List(query, key), pred, xs => pred(xs(0), xs(1)), _ == 1) match
      case List(q, k) => (k, q)
      case _          => throw IllegalStateException("two arguments")

  private def finNumeric(v: Vec): Map[Value, Int] =
    val l = linear(v)
    bounds(v, l) match
      case (Some(lo), Some(hi)) if hi - lo < MaxValues =>
        (lo to hi).map(x => (x: Value) -> cmp(l - lin(x), true)).toMap
      case (Some(_), Some(_)) => throw VariantError(s"a number with more than $MaxValues values is used as a symbol")
      case _ => throw VariantError("an unbounded number (a count or a position) is used as a symbol, for instance " +
        "in a selector or a table; pass --max-length N to verify words up to length N")

  private def linear(v: Vec): Lin =
    val known = linMemo.get(v)
    if known != null then known
    else
      val r = v match
        case _: Pos    => position
        case l: Linear => l.terms.foldLeft(lin(l.const)) { case (s, (c, x)) => s + linear(x) * c }
        case c: IfV    => ite(truth(c.cond), linear(c.yes), linear(c.no))
        case s: Sum    => sum(s)
        case _         =>
          // One conditional per value; the most common value 0 needs none.
          fin(v).toList.sortBy(_._1.toString).foldLeft(lin(0)) { case (s, (x, b)) => s + ite(b, lin(num(x)), lin(0)) }
      linMemo.put(v, r)
      r

  private def truth(v: Vec): Int =
    if isNumeric(v) then not(cmp(linear(v), true)) else or(fin(v).collect { case (x, b) if num(x) != 0 => b })

  private def finCompute(v: Vec): Map[Value, Int] = v match
    case _: Token   => p.alphabet.map((x, l) => x -> node(Letter(l))).toMap
    case m: MapV    => table(m)
    case m: PosMod  =>
      if m.m == 1 then Map(0L -> T)
      else (0 until m.m).map(o => (o.toLong: Value) -> node(Mod(m.m, Math.floorMod(o - (if hasBos then 1 else 0), m.m)))).toMap
    case c: Compare => bit(cmp(linear(c.e), c.equal))
    case s: Shift   =>
      val f = fin(s.value)
      val start = atBos(s.value)
      // Position i - by is a letter, BOS (at i = by), or missing.
      (f.keySet ++ start + s.default).iterator.map { x =>
        x -> (start match
          case _ if s.by == 0 => f.getOrElse(x, F)
          case None => back(f.getOrElse(x, F), s.by, x == s.default)
          case Some(b) => or(List(back(f.getOrElse(x, F), s.by, false),
            if x == b then cmp(position - lin(s.by), true) else F,
            if x == s.default then cmp(position - lin(s.by - 1), false) else F)))
      }.toMap
    case a: Attend  => attend(a)
    case r: Reduced => reduced(r)
    case _          => throw VariantError("not a finite vector")

  private def bit(b: Int): Map[Value, Int] = Map(1L -> b, 0L -> not(b))

  private def table(m: MapV): Map[Value, Int] =
    val args = grouped(m.args, m.f, m.f, _ => false).map(a => fin(a).toList)
    if args.map(a => BigInt(a.length)).product > MaxTuples then
      throw VariantError(s"a table with more than $MaxTuples entries")
    val groups = mutable.LinkedHashMap.empty[Value, mutable.ArrayBuffer[Int]]
    def go(rest: List[List[(Value, Int)]], values: List[Value], conds: List[Int]): Unit = rest match
      case Nil => groups.getOrElseUpdate(m.f(values.reverse), mutable.ArrayBuffer.empty) += and(conds)
      case a :: more => a.foreach((x, b) => go(more, x :: values, b :: conds))
    go(args, Nil, Nil)
    if groups.size == 1 then Map(groups.head._1 -> T)
    else
      // The largest group is the complement of the others: exactly one tuple holds.
      val largest = groups.maxBy(_._2.length)._1
      val small = groups.iterator.filter(_._1 != largest).map((x, bs) => x -> or(bs)).toMap
      small + (largest -> not(or(small.values)))

  /** The queries grouped by the set of keys they select: for each group, the
    * Boolean "the query is in the group" and the selected keys. */
  private def groups(key: Vec, query: Vec, pred: Pred): List[(Int, Set[Value])] =
    val keys = fin(key).keySet ++ atBos(key)
    fin(query).toList.groupBy((q, _) => keys.filter(k => pred(q, k))).toList
      .map((ks, qs) => (if qs.length == fin(query).size then T else or(qs.map(_._2)), ks))

  private def selected(key: Vec, ks: Set[Value]): Int =
    val f = fin(key)
    if f.keySet.subsetOf(ks) then T else or(ks.toList.flatMap(f.get))

  private def merge(parts: List[(Int, Map[Value, Int])]): Map[Value, Int] =
    parts.flatMap(_._2.keys).distinct.map(x => x -> or(parts.map((g, m) => and(g, m.getOrElse(x, F))))).toMap

  private def selectedBy(a: Attend, q: Value): Set[Value] = (fin(a.key).keySet ++ atBos(a.key)).filter(a.pred(q, _))

  private def attend(program: Attend): Map[Value, Int] =
    val (key, query) = groupedSelector(program.key, program.query, program.pred)
    val a = Attend(program.pick, key, query, program.value, program.pred, program.strict, program.default)
    val vals = fin(a.value)
    val bosValue = atBos(a.value)
    val all = vals.keySet ++ bosValue ++ (if a.pick == Pick.Closest then None else a.default)
    // Up to and including this letter, or strictly before it.
    def seenBy(x: Int, init: Boolean) = if a.strict then back(x, 1, init) else x
    merge(groups(a.key, a.query, a.pred).map { (g, ks) =>
      val here = selected(a.key, ks)
      val bosHit = atBos(a.key).exists(ks)
      val none = not(seenBy(latch(here, F, bosHit), bosHit))
      g -> all.toList.map { x =>
        val hereX = and(here, vals.getOrElse(x, F))
        val value = a.pick match
          case Pick.Last =>
            val init = bosHit && bosValue.contains(x)
            or(seenBy(latch(hereX, here, init), init), if a.default.contains(x) then none else F)
          case Pick.First =>
            val init = bosHit && bosValue.contains(x)
            val seenBefore = back(latch(here, F, bosHit), 1, bosHit)
            or(seenBy(latch(and(hereX, not(seenBefore)), F, init), init), if a.default.contains(x) then none else F)
          case Pick.Closest =>
            if !hasBos then throw VariantError("select_closest needs a program with a BOS token")
            // The nearest match before this letter; BOS if there is none.
            val init = bosValue.contains(x)
            val nearest = latch(hereX, here, init)
            val self = if p.maxLength.isDefined then and(here, selfWins(a.key, ks, here, bosHit)) else ownMatch(a, ks, here, bosHit)
            or(and(self, vals.getOrElse(x, F)), and(not(self), or(and(here, back(nearest, 1, init)), and(not(here), nearest))))
        x -> value
      }.toMap
    })

  /** Without a length bound: does this letter match, and is it its own closest match? The cases in which that does not
    * depend on two unbounded numbers, or does not matter, come first. */
  private def ownMatch(a: Attend, ks: Set[Value], here: Int, bosHit: Boolean): Int =
    // The values of other at the letters whose key is in ks, if key and other are computed from the same finite vectors.
    def among(other: Vec): Set[Value] = together(a.key, other).fold(fin(other).keySet)(_.collect { case (k, x) if ks(k) => x })
    val positions = groupedPositions.get(a.key) match
      case null  => None
      case parts => // the number of positions, from 0, whose key is in ks
        val sizes = parts.filter(q => ks(Cuts.sample(q))).map((lo, hi) => hi.map(h => (h - lo.fold(0L)(_ max 0L) + 1) max 0L))
        Option.when(sizes.forall(_.isDefined))(sizes.flatten.sum)
    if here == F then F
    // No query of the group is at a letter that it selects.
    else if (a.key eq a.query) && !fin(a.query).keySet.exists(q => ks(q) && selectedBy(a, q) == ks) then F
    else if !among(a.query).exists(selectedBy(a, _) == ks) then F
    // BOS and all letters match: there is always an earlier match at distance 1, and at least two matches.
    else if here == T && bosHit then F
    // All letters match, but not BOS: the same from the second letter on.
    else if here == T then cmp(count(here) - lin(1), false)
    // All matches have the same value, so that the choice does not matter.
    else if (among(a.value) ++ (if bosHit then atBos(a.value) else None)).size <= 1 then here
    else if positions.exists(_ <= MaxOwn) then and(here, selfWins(positions.get.toInt, here, bosHit))
    else node(Own(here, bosHit))

  private val MaxOwn = 30

  /** The pairs of values that two vectors can have at one letter, if both are functions of the same few finite vectors. */
  private def together(v: Vec, w: Vec): Option[Set[(Value, Value)]] =
    def roots(x: Vec): List[Vec] = x match
      case m: MapV if !m.args.exists(unbounded) => m.args.flatMap(roots)
      case _                                    => List(x)
    val rs = (roots(v) ++ roots(w)).foldLeft(List.empty[Vec])((xs, x) => if xs.exists(_ eq x) then xs else x :: xs)
    if rs.exists(unbounded) || rs.map(r => BigInt(fin(r).size)).product > 10000 then None
    else
      def value(x: Vec, at: List[(Vec, Value)]): Value = at.find(_._1 eq x).map(_._2).getOrElse(x match
        case m: MapV => m.f(m.args.map(value(_, at)))
        case _       => throw IllegalStateException("not a root"))
      val rows = rs.foldLeft(List(List.empty[(Vec, Value)]))((xs, r) => xs.flatMap(x => fin(r).keys.map(y => (r, y) :: x)))
      try Some(rows.map(at => (value(v, at), value(w, at))).toSet)
      catch case _: VariantError => None // a table without a value for a combination

  private def selfWins(key: Vec, ks: Set[Value], here: Int, bosHit: Boolean): Int =
    selfWins(key match { case _: Pos => ks.size; case _ => p.maxLength.get + 1 }, here, bosHit)

  /** On a match at this letter: with m matches so far, at most `most`, is there none among the m positions before? */
  private def selfWins(most: Int, here: Int, bosHit: Boolean): Int =
    if most <= 1 then T
    else
      val matches = count(here) + lin(if bosHit then 1 else 0)
      or((1 to most).map { m =>
        val isM = cmp(matches - lin(m), true)
        // m = 1: this letter is the only match.
        if m == 1 then isM
        else and(List(isM, cmp(window(here, 1, m), true),
          if bosHit then not(cmp(position - lin(m), false)) else T))
      })

  private def sum(program: Sum): Lin =
    val (key, query) = groupedSelector(program.key, program.query, program.pred)
    val s = Sum(key, query, program.value, program.pred)
    val parts = groups(s.key, s.query, s.pred).map { (g, ks) =>
      val here = selected(s.key, ks)
      val start = if atBos(s.key).exists(ks) then num(atBos(s.value).get) else 0L
      g -> (total(here, s.value) + lin(start))
    }
    // In a long chain, `ite` would subtract the rest once per part, and the bounds would double each time.
    if parts.length <= 4 then parts.init.foldRight(parts.last._2) { case ((g, l), rest) => ite(g, l, rest) }
    else parts.init.foldRight(parts.last._2) { case ((g, l), rest) =>
      if g == T || l == rest then l else if g == F then rest else Lin(Map(Conditional(g, l, rest) -> 1L), 0) }

  /** The sum of v(j) over the letters j <= i with here(j). */
  private def total(here: Int, v: Vec): Lin =
    if !isNumeric(v) then
      fin(v).toList.foldLeft(lin(0)) { case (s, (x, b)) => s + count(and(here, b)) * num(x) }
    else
      val l = linear(v)
      bounds(v, l) match
        case (Some(lo), Some(hi)) if hi - lo < MaxValues =>
          // v = lo + the number of t in lo + 1 .. hi with v >= t
          (lo + 1 to hi).foldLeft(count(here) * lo)((s, t) => s + count(and(here, cmp(lin(t) - l, false))))
        case _ => throw VariantError("a sum over an unbounded number (a count or a position); " +
          "pass --max-length N to verify words up to length N")

  private def reduced(r: Reduced): Map[Value, Int] =
    if hasBos then throw VariantError("min, max and mean need a program without BOS")
    val vals = fin(r.value)
    merge(groups(r.key, r.query, r.pred).map { (g, ks) =>
      val here = selected(r.key, ks)
      val none = not(latch(here, F, false))
      val xs = vals.keys.map(num).toList.sorted
      val m = r.op match
        case Reduce.Min | Reduce.Max =>
          val seen = xs.map(x => x -> latch(and(here, vals(x)), F, false)).toMap
          xs.map { x =>
            val better = xs.filter(y => if r.op == Reduce.Max then y > x else y < x)
            (x: Value) -> and(seen(x), not(or(better.map(seen))))
          }.toMap
        case Reduce.Mean =>
          if xs.headOption.exists(_ < 0) then throw VariantError("mean over negative values")
          val total = xs.foldLeft(lin(0))((s, x) => s + count(and(here, vals(x))) * x)
          val n = count(here)
          xs.headOption.toList.flatMap(lo => lo to xs.last).map { x =>
            // x <= total / n < x + 1
            (x: Value) -> and(List(not(none), cmp(n * x - total, false), cmp(total + lin(1) - n * (x + 1), false)))
          }.toMap
      g -> (m + ((r.default: Value) -> or(m.getOrElse(r.default, F), none)))
    })

  // -- C-RASP rules ------------------------------------------------------------------------

  private val bools = mutable.ArrayBuffer.empty[BoolRule]
  private val counts = mutable.ArrayBuffer.empty[CountRule]
  private val names = mutable.HashMap.empty[Int, String]
  private val races = mutable.ArrayBuffer.empty[Race]
  private val atomNames = mutable.HashMap.empty[(Atom, Int), String]

  private def ref(x: Int): BoolExpr = nodes(x) match
    case Letter(c) => BoolAtomInitial(c)
    case Mod(m, o) => BoolAtomPositionPeriod(m, o)
    case NotB(y)   => BoolExprNot(ref(y))
    case _         => BoolAtomBoolRule(name(x))

  private def name(x: Int): String = names.getOrElse(x, {
    def define(body: BoolExpr): String =
      val n = s"B${bools.length}"
      bools += BoolRule(n, body)
      n
    val n = nodes(x) match
      case True      => define(BoolAtomEqual(CountAtomConst("0"), CountAtomConst("0")))
      case False     => define(BoolAtomEqual(CountAtomConst("0"), CountAtomConst("1")))
      case AndB(xs)  => define(xs.toList.sorted.map(ref).reduceLeft(BoolExprAnd(_, _)))
      case OrB(xs)   => define(xs.toList.sorted.map(ref).reduceLeft(BoolExprOr(_, _)))
      case Cmp(l, e) =>
        val (left, right) = (side(l, 1), side(l, -1))
        define(if e then BoolAtomEqual(left, right) else BoolAtomComparison(false, left, right))
      case Back(y, k) =>
        val body = CountAtomCounting(ref(y), Some(k), None)
        val q = s"C${counts.length}"
        counts += CountRule(q, body)
        define(held(q))
      case Latch(s, r) =>
        val (set, reset) = (if s == F then None else Some(ref(s)), if r == F then None else Some(BoolExprNot(ref(r))))
        val q = s"C${counts.length}"
        val at = counts.length
        counts += CountRule(q, CountAtomConst("0")) // filled in below, once the rule has a name
        val keep = reset.fold(held(q))(BoolExprAnd(_, held(q)))
        val n = define(set.fold(keep)(BoolExprOr(_, keep)))
        counts(at) = CountRule(q, CountAtomCounting(BoolAtomBoolRule(n), Some(1), None))
        n
      case Own(h, bos) =>
        val (here, matches) = (name(h), doubled(Count(h), 0))
        val n = define(BoolAtomEqual(CountAtomConst("0"), CountAtomConst("1"))) // no C-RASP: Direct gives it its meaning
        races += Race(n, here, matches, bos)
        n
      case _         => define(ref(x)) // only for the output and for conditions
    names(x) = n
    n
  })

  private def held(q: String): BoolExpr = BoolAtomComparison(false, CountAtomConst("1"), CountAtomCountRule(q))

  /** The terms of l whose coefficients have this sign, as a nonnegative combination. */
  private def side(l: Lin, sign: Int): CountExpr =
    val terms = l.terms.toList.filter((_, c) => c.sign == sign)
      .map((a, c) => times(a, c.abs)).sortBy(_.toString)
    val const = if l.const.sign == sign then List(CountAtomConst(l.const.abs.toString)) else Nil
    (terms ++ const).reduceLeftOption(CountExprAdd(_, _)).getOrElse(CountAtomConst("0"))

  private def linExpr(l: Lin): CountExpr =
    val (a, b) = (side(l, 1), side(l, -1))
    if b == CountAtomConst("0") then a else CountExprSubtract(a, b)

  /** c * atom: C-RASP has no products, so add the doublings of the atom. */
  private def times(a: Atom, c: Long): CountExpr =
    (0 to 62).filter(k => (c >> k & 1) == 1).map(k => CountAtomCountRule(doubled(a, k)): CountExpr)
      .reduceLeft(CountExprAdd(_, _))

  private def doubled(a: Atom, k: Int): String = atomNames.getOrElse((a, k), {
    val body: CountExpr =
      if k > 0 then { val h = CountAtomCountRule(doubled(a, k - 1)); CountExprAdd(h, h) }
      else a match
        case Count(x)            => CountAtomCounting(ref(x), None, None)
        case Window(x, from, to) => CountAtomCounting(ref(x), Some(from), Some(to))
        case Ite(i)              =>
          val (c, y, n) = conditionals(i)
          CountExprConditional(name(c), linExpr(y), linExpr(n))
    val n = s"C${counts.length}"
    counts += CountRule(n, body)
    atomNames((a, k)) = n
    n
  })

  lazy val result: CRASP =
    val short = p.maxLength.fold(T)(n => cmpLength(n))
    val out = and(short, truth(p.accept))
    val body = ref(out)
    bools += BoolRule("Out", body)
    CRASP(p.letters.toSet, bools.toList, counts.toList)

  lazy val direct: Direct = { val c = result; Direct(c, races.toList) }

  /** Is v a number that may have unboundedly many values? */
  def isNumber(v: Vec): Boolean = unbounded(v)

  /** The rules for the output at every position; instead of `result`, in an object of its own. */
  def outputRules(o: Outputs, number: Boolean): OutputRules =
    def direct = Direct(CRASP(p.letters.toSet, bools.toList, counts.toList), races.toList)
    o match
      case Outputs.OfValue(v) if number =>
        val body = linExpr(linear(v))
        counts += CountRule("Number", body)
        OutputRules(direct, Nil, Some("Number"))
      case _ =>
        val bits: List[(String, Int)] = o match
          case Outputs.OfValue(v)   => fin(v).toList.groupBy(_._1.toString).toList.map((x, bs) => x -> or(bs.map(_._2)))
          case Outputs.OfLabels(xs) => xs.map((x, b) => x -> truth(b))
        val rules = bits.filter(_._2 != F).sortBy(_._1).zipWithIndex.map { case ((x, b), k) =>
          val body = ref(b)
          bools += BoolRule(s"Out_$k", body)
          (x, s"Out_$k", true) }
        OutputRules(direct, rules, None)

  /** length <= n; not simplified with the bound that it enforces. */
  private def cmpLength(n: Int): Int = node(Cmp(count(T) - lin(n), false))

object ToCrasp:
  def apply(p: Program): CRASP = crasp(direct(p))

  /** The program in C-RASP, or in C-RASP with races, which only Lustre can express. */
  def direct(p: Program): Direct = new ToCrasp(p).direct
  def crasp(d: Direct): CRASP =
    if d.races.isEmpty then d.crasp
    else throw VariantError("a letter can be its own closest match (select_closest), which depends on the number of matches and on " +
      "the distance to the last one; there is no translation into C-RASP for words of every length. rasp verify asks " +
      "Kind2 about such a program; or pass --max-length N")

  /** The program restricted to words of at most n letters. */
  def restrict(c: CRASP, output: String, n: Int): CRASP =
    val taken = (c.boolRules.map(_.name) ++ c.countRules.map(_.name)).map(_.toLowerCase).toSet
    def fresh(s: String) = Iterator.iterate(s)(_ + "_").find(x => !taken(x.toLowerCase)).get
    val (len, all, out) = (fresh("Len"), fresh("All"), fresh("Short"))
    CRASP(c.alphabet,
      c.boolRules ++ List(BoolRule(all, BoolAtomEqual(CountAtomConst("0"), CountAtomConst("0"))),
        BoolRule(out, BoolExprAnd(BoolAtomBoolRule(output),
          BoolAtomComparison(false, CountAtomCountRule(len), CountAtomConst(n.toString))))),
      c.countRules :+ CountRule(len, CountAtomCounting(BoolAtomBoolRule(all), None, None)))

  // -- printing ------------------------------------------------------------------------------

  def show(c: CRASP): String =
    val sb = StringBuilder()
    sb ++= "ALPHABET: " ++= c.alphabet.toList.sorted.mkString(" ") ++= "\n\n"
    c.boolRules.foreach(r => sb ++= s"${r.name} = ${b(r.body, true)}\n")
    if c.countRules.nonEmpty then sb ++= "\n"
    c.countRules.foreach(r => sb ++= s"${r.name} = ${n(r.body, true)}\n")
    sb.toString

  private def wrap(s: String, top: Boolean) = if top then s else s"($s)"

  /** Chains of the same operator print without parentheses (both associate to the left). */
  private def b(e: BoolExpr, top: Boolean = false): String = e match
    case BoolAtomBoolRule(x) => x
    case BoolAtomInitial(x)  => x
    case BoolExprNot(x)      => "!" + b(x)
    case BoolExprAnd(l, r)   => wrap(s"${b(l, l.isInstanceOf[BoolExprAnd])} & ${b(r)}", top)
    case BoolExprOr(l, r)    => wrap(s"${b(l, l.isInstanceOf[BoolExprOr])} | ${b(r)}", top)
    case BoolAtomComparison(strict, l, r) =>
      wrap(s"${n(l, true)} ${if strict then "<" else "<="} ${n(r, true)}", top)
    case BoolAtomEqual(l, r) => wrap(s"${n(l, true)} = ${n(r, true)}", top)
    case BoolAtomPositionPeriod(m, o) => s"%$m=$o"

  private def n(e: CountExpr, top: Boolean = false): String = e match
    case CountAtomCounting(x, start, end) =>
      val window = (start, end) match
        case (None, _)          => "#"
        case (Some(k), None)    => s"#<($k) "
        case (Some(k), Some(m)) => s"#<($k,$m) "
      window + (x match
        case BoolAtomBoolRule(_) | BoolAtomInitial(_) => b(x)
        case _                                        => "(" + b(x, true) + ")")
    case CountAtomConst(v)       => v
    case CountAtomCountRule(x)   => x
    case CountExprAdd(l, r)      => wrap(s"${n(l, l.isInstanceOf[CountExprAdd])} + ${n(r)}", top)
    case CountExprSubtract(l, r) => wrap(s"${n(l)} - ${n(r)}", top)
    case CountExprMin(l, r)      => s"min(${n(l, true)}, ${n(r, true)})"
    case CountExprMax(l, r)      => s"max(${n(l, true)}, ${n(r, true)})"
    case CountExprConditional(c, t, f) => wrap(s"$c ? ${n(t)} : ${n(f)}", top)
