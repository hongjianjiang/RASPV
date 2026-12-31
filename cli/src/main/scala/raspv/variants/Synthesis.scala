package raspv.variants

import java.util.Arrays
import scala.collection.mutable
import scala.util.Random

/** Learns accept/reject programs in the original RASP, RASP-L or S-RASP from labelled words.
  *
  * A bottom-up search over the operations of the language itself. It builds truth values and counts stage by stage,
  * cheap ones first, and keeps one expression for each behaviour on the samples. The program is the cheapest
  * conjunction or disjunction of at most four truth values that labels all samples correctly at their last letter.
  * Counts and positions are only compared, never used as symbols, so that the programs need no length bound. */
object Synthesis:
  /** Truth values at the positions of a word, from 1. */
  enum B:
    case Tok(letter: Int)
    case Start
    /** The position is r modulo m. */
    case Mod(m: Int, r: Int)
    case Not(x: B)
    case And(x: B, y: B)
    case Or(x: B, y: B)
    /** The value one position before; false at the first one. */
    case Prev(x: B)
    /** Does x hold at some position up to this one? */
    case Ever(x: B)
    /** The value at the nearest (or the first) earlier position with this key; false if there is none. */
    case Look(nearest: Boolean, key: B, value: B)
    /** terms + k <= 0, or = 0 */
    case Cmp(terms: List[(Int, N)], k: Int, equal: Boolean)
  enum N:
    /** The positions up to this one where x holds. */
    case Count(x: B)
    /** The positions up to this one with the same letter. */
    case Own
    case Pos
  import B.*, N.*

  def cost(b: B): Int = b match
    case Tok(_) | Start   => 1
    case Mod(_, _)        => 2
    case Not(x)           => cost(x) + 1
    case And(x, y)        => cost(x) + cost(y) + 1
    case Or(x, y)         => cost(x) + cost(y) + 1
    case Prev(x)          => cost(x) + 1
    case Ever(x)          => cost(x) + 1
    case Look(_, k, v)    => cost(k) + cost(v) + 2
    case Cmp(ts, k, _)    => ts.map((c, n) => cost(n) + c.abs - 1).sum + ts.length + k.abs
  def cost(n: N): Int = n match
    case Count(x) => cost(x) + 1
    case Own      => 2
    case Pos      => 1

  /** What a language offers, how a program is written in it, and the extension of its files. */
  sealed abstract class Dialect(val name: String, val extension: String):
    def own: Boolean = false
    def look: Boolean = false
    def print(alphabet: List[String], accept: B): String
  val Dialects: List[Dialect] = List(OriginalRasp, RaspLDialect, SRaspDialect)

  /** Names each part of a program once. */
  private final class Names(line: (String, String) => String):
    val lines = mutable.ListBuffer.empty[String]
    private val known = mutable.HashMap.empty[String, String]
    private var (bits, numbers) = (0, 0)
    def bit(definition: String): String = define(definition, { bits += 1; s"b$bits" })
    def number(definition: String): String = define(definition, { numbers += 1; s"n$numbers" })
    def define(definition: String, name: => String): String =
      known.getOrElseUpdate(definition, { val n = name; lines += line(n, definition); n })

  /** The two sides of a comparison, without subtraction. */
  private def sides(ts: List[(Int, String)], k: Int): (String, String) =
    def side(sign: Int) =
      val xs = ts.filter(_._1 * sign > 0).flatMap((c, n) => List.fill(c.abs)(n)) ++ (if k * sign > 0 then List(k.abs.toString) else Nil)
      if xs.isEmpty then "0" else xs.mkString(" + ")
    (side(1), side(-1))

  object OriginalRasp extends Dialect("rasp", "rasp"):
    override def own = true
    def print(alphabet: List[String], accept: B): String =
      val names = Names((n, d) => s"$n = $d;")
      def before(d: String) = { names.define("select(indices, indices, <=)", "before"); d }
      def b(e: B): String = e match
        case Tok(l)       => names.define(s"tokens == \"${alphabet(l)}\"", s"is_${alphabet(l)}")
        case Start        => names.bit("indices == 0")
        case Mod(m, r)    => names.bit(s"indices % $m == ${(r + m - 1) % m}")
        case Not(x)       => names.bit(s"not ${b(x)}")
        case And(x, y)    => names.bit(s"${b(x)} and ${b(y)}")
        case Or(x, y)     => names.bit(s"${b(x)} or ${b(y)}")
        case Prev(x)      => names.bit(s"shift(${b(x)}, 1, False)")
        case Ever(x)      => val v = b(x); names.bit(before(s"has_focus(select($v, True, ==) and before)"))
        case Cmp(ts, k, equal) =>
          val (l, r) = sides(ts.map((c, x) => c -> n(x)), k)
          names.bit(s"$l ${if equal then "==" else "<="} $r")
        case Look(_, _, _) => throw IllegalStateException("not an operation of RASP")
      def n(e: N): String = e match
        case Count(x) => val v = b(x); names.number(before(s"selector_width(select($v, True, ==) and before)"))
        case Own      => names.number(before("selector_width(select(tokens, tokens, ==) and before)"))
        case Pos      => names.number("indices + 1")
      val out = b(accept)
      (s"# alphabet: ${alphabet.mkString(" ")}" :: names.lines.toList).mkString("\n") + s"\naccept = $out;\n"

  object RaspLDialect extends Dialect("rasp-l", "py"):
    override def own = true
    def print(alphabet: List[String], accept: B): String =
      val names = Names((n, d) => s"    $n = $d")
      def b(e: B): String = e match
        case Tok(l)       => names.define(s"x == $l", s"is_${alphabet(l)}")
        case Start        => names.bit("indices(x) == 0")
        case Mod(m, r)    => names.bit(s"indices(x) % $m == ${(r + m - 1) % m}")
        case Not(x)       => names.bit(s"~${b(x)}")
        case And(x, y)    => names.bit(s"${b(x)} & ${b(y)}")
        case Or(x, y)     => names.bit(s"${b(x)} | ${b(y)}")
        case Prev(x)      => names.bit(s"shift_right(${b(x)}, 1, default=0)")
        case Ever(x)      => names.bit(s"has_seen(${b(x)}, full(x, 1))")
        case Cmp(ts, k, equal) =>
          val (l, r) = sides(ts.map((c, x) => c -> n(x)), k)
          names.bit(s"$l ${if equal then "==" else "<="} $r")
        case Look(_, _, _) => throw IllegalStateException("not an operation of RASP-L")
      def n(e: N): String = e match
        case Count(x) => names.number(s"cumsum(${b(x)})")
        case Own      => names.number("num_prev(x, x)")
        case Pos      => names.number("indices(x) + 1")
      val out = b(accept)
      s"alphabet = {${alphabet.zipWithIndex.map((a, i) => s"\"$a\": $i").mkString(", ")}}\n\n\ndef accept(x):\n" +
        names.lines.mkString("\n") + s"\n    return $out\n"

  object SRaspDialect extends Dialect("s-rasp", "srasp"):
    override def look = true
    /** The value at BOS, position 0, which is no position of the word. */
    private def atBos(e: B): Boolean = e match
      case Tok(_) | Start | Prev(_) | Ever(_) | Look(_, _, _) => false
      case Mod(_, r)         => r == 0
      case Not(x)            => !atBos(x)
      case And(x, y)         => atBos(x) && atBos(y)
      case Or(x, y)          => atBos(x) || atBos(y)
      case Cmp(_, k, equal)  => if equal then k == 0 else k <= 0
    def print(alphabet: List[String], accept: B): String =
      val names = Names((n, d) => s"$n = $d")
      /** False at BOS. */
      def inside(e: B): String = if atBos(e) then { val v = b(e); names.bit(s"$v & pos > 0") } else b(e)
      def b(e: B): String = e match
        case Tok(l)       => names.define(s"symbol ${alphabet(l)}", s"is_${alphabet(l)}")
        case Start        => names.bit("pos = 1")
        case Mod(m, r)    => names.bit(s"pos % $m = $r")
        case Not(x)       => names.bit(s"!${b(x)}")
        case And(x, y)    => names.bit(s"${b(x)} & ${b(y)}")
        case Or(x, y)     => names.bit(s"${b(x)} | ${b(y)}")
        case Prev(x)      => names.bit(s"rightmost(pos@j = pos@i - 1, ${inside(x)}@j)")
        case Ever(x)      => val v = inside(x); names.bit(s"$v | ${names.bit(s"rightmost($v@j, true)")}")
        case Look(near, k, v) => names.bit(s"${if near then "rightmost" else "leftmost"}(${inside(k)}@j, ${b(v)}@j)")
        case Cmp(ts, k, equal) =>
          val (l, r) = sides(ts.map((c, x) => c -> n(x)), k)
          names.bit(s"$l ${if equal then "=" else "<="} $r")
      def n(e: N): String = e match
        case Count(x) => names.number(s"psum(${inside(x)})")
        case Pos      => "pos"
        case Own      => throw IllegalStateException("not an operation of S-RASP")
      val out = b(accept)
      (s"alphabet ${alphabet.mkString(" ")}" :: names.lines.toList).mkString("\n") + s"\noutput $out\n"

  // -- the values on the samples ----------------------------------------------------------------------------

  /** The facts that D-RASP can compute: no Look, and nothing in the printed C-RASP program refers to itself ("held at
    * some position so far" is a count of at least 1), so that raspv.drasp.FromCrasp translates it. Not among the
    * dialects of `rasp learn`; `drasp synthesize --learner bottom-up` uses it. */
  object DraspDialect extends Dialect("d-rasp", "crasp"):
    override def own = true
    def print(alphabet: List[String], accept: B): String =
      val names = Names((n, d) => s"$n = $d")
      def bit(d: String) = names.bit(d).replace('b', 'B')
      def number(d: String) = names.number(d).replace('n', 'C')
      def every = bit(s"${alphabet.head} | !${alphabet.head}")
      def b(e: B): String = e match
        case Tok(l)       => bit(alphabet(l))
        case Start        => bit(s"!${b(Prev(Or(Tok(0), Not(Tok(0)))))}")
        case Mod(m, r)    => bit(s"%$m = ${(r + m - 1) % m}")
        case Not(x)       => bit(s"!${b(x)}")
        case And(x, y)    => bit(s"${b(x)} & ${b(y)}")
        case Or(x, y)     => bit(s"${b(x)} | ${b(y)}")
        case Prev(x)      => bit(s"1 <= ${number(s"#<(1) ${b(x)}")}")
        case Ever(x)      => bit(s"1 <= ${n(Count(x))}")
        case Cmp(ts, k, equal) =>
          val (l, r) = sides(ts.map((c, x) => c -> n(x)), k)
          bit(s"$l ${if equal then "=" else "<="} $r")
        case Look(_, _, _) => throw IllegalStateException("not an operation of D-RASP")
      def n(e: N): String = e match
        case Count(x) => number(s"# ${b(x)}")
        case Pos      => number(s"# $every")
        case Own      => alphabet.indices.init.foldRight(n(Count(Tok(alphabet.length - 1)))) { (l, rest) =>
          number(s"${b(Tok(l))} ? ${n(Count(Tok(l)))} : $rest") }
      val out = b(accept)
      val rules = names.lines.toList.map(l => l.replaceFirst("^b", "B").replaceFirst("^n", "C"))
      s"ALPHABET: ${alphabet.mkString(" ")}\n\n" + rules.mkString("\n") + s"\nOut = $out\n"

  /** Nonempty words, one after the other: position p of all words has bit p. */
  final class Words(alphabet: List[String], words: IndexedSeq[Seq[String]]):
    private val index = alphabet.zipWithIndex.toMap
    val total: Int = words.map(_.length).sum
    val size: Int = (total + 63) / 64
    private val letter = new Array[Int](total)
    /** The position in its word, from 1. */
    private val pos = new Array[Int](total)
    val last: Array[Int] =
      var p = 0
      words.map { w =>
        require(w.nonEmpty)
        for (x, i) <- w.zipWithIndex do
          letter(p) = index.getOrElse(x, throw VariantError(s"'$x' is not in the alphabet ${alphabet.mkString(" ")}"))
          pos(p) = i + 1
          p += 1
        p - 1 }.toArray

    private def bits(f: Int => Boolean): Array[Long] =
      val out = new Array[Long](size)
      var p = 0
      while p < total do { if f(p) then out(p >> 6) |= 1L << p; p += 1 }
      out
    private def get(x: Array[Long], p: Int) = (x(p >> 6) >>> p & 1) != 0
    def not(x: Array[Long]): Array[Long] =
      val out = x.map(~_)
      if (total & 63) != 0 then out(size - 1) &= (1L << total) - 1
      out
    def and(x: Array[Long], y: Array[Long]): Array[Long] = { val z = x.clone; var i = 0; while i < size do { z(i) &= y(i); i += 1 }; z }
    def or(x: Array[Long], y: Array[Long]): Array[Long] = { val z = x.clone; var i = 0; while i < size do { z(i) |= y(i); i += 1 }; z }
    def prev(x: Array[Long]): Array[Long] = bits(p => pos(p) > 1 && get(x, p - 1))
    def ever(x: Array[Long]): Array[Long] =
      var on = false
      bits { p => on = (on && pos(p) > 1) || get(x, p); on }
    def look(nearest: Boolean, key: Array[Long], value: Array[Long]): Array[Long] =
      var (found, v) = (false, false)
      bits { p =>
        if pos(p) == 1 then { found = false; v = false }
        else if get(key, p - 1) && (nearest || !found) then { found = true; v = get(value, p - 1) }
        v }
    def count(x: Array[Long]): Array[Int] =
      val out = new Array[Int](total)
      var (p, c) = (0, 0)
      while p < total do
        if pos(p) == 1 then c = 0
        if get(x, p) then c += 1
        out(p) = c
        p += 1
      out
    def compare(ts: List[(Int, Array[Int])], k: Int, equal: Boolean): Array[Long] =
      val sum = new Array[Int](total)
      Arrays.fill(sum, k)
      for (c, xs) <- ts do { var p = 0; while p < total do { sum(p) += c * xs(p); p += 1 } }
      if equal then bits(sum(_) == 0) else bits(sum(_) <= 0)
    /** The values at the last letters. */
    def ends(x: Array[Long]): Array[Long] =
      val out = new Array[Long]((last.length + 63) / 64)
      var w = 0
      while w < last.length do { if get(x, last(w)) then out(w >> 6) |= 1L << w; w += 1 }
      out

    def value(b: B): Array[Long] = b match
      case Tok(l)          => bits(letter(_) == l)
      case Start           => bits(pos(_) == 1)
      case Mod(m, r)       => bits(pos(_) % m == r)
      case Not(x)          => not(value(x))
      case And(x, y)       => and(value(x), value(y))
      case Or(x, y)        => or(value(x), value(y))
      case Prev(x)         => prev(value(x))
      case Ever(x)         => ever(value(x))
      case Look(near, k, v) => look(near, value(k), value(v))
      case Cmp(ts, k, eq)  => compare(ts.map((c, n) => c -> value(n)), k, eq)
    def value(n: N): Array[Int] = n match
      case Count(x) => count(value(x))
      case Pos      => pos
      case Own      =>
        val seen = new Array[Int](alphabet.length)
        Array.tabulate(total) { p =>
          if pos(p) == 1 then Arrays.fill(seen, 0)
          seen(letter(p)) += 1
          seen(letter(p)) }

  // -- the search ---------------------------------------------------------------------------------------------

  private final class Bits(val a: Array[Long]):
    override val hashCode = Arrays.hashCode(a)
    override def equals(o: Any) = o match { case b: Bits => Arrays.equals(a, b.a); case _ => false }
  private final class Feature(val e: B, val cost: Int, val bits: Array[Long], val tie: Int)

  /** errors: samples that the program labels wrongly. stage: how deep the search went. */
  final case class Result(accept: B, errors: Int, stage: Int, features: Int)

  /** effort multiplies the sizes of the stages; programs in `avoid` are not found again. */
  def learn(alphabet: List[String], samples: Seq[(Seq[String], Boolean)], dialect: Dialect, seed: Int = 0, effort: Int = 1,
      avoid: Set[B] = Set.empty): Result =
    val data = samples.filter(_._1.nonEmpty).toIndexedSeq
    if data.isEmpty then throw VariantError("no nonempty sample words")
    Search(alphabet, Words(alphabet, data.map(_._1)), data.map(_._2).toArray, dialect, Random(seed), effort, avoid).run()

  private final class Search(alphabet: List[String], d: Words, labels: Array[Boolean], dialect: Dialect, random: Random, effort: Int,
      avoid: Set[B]):
    private val m = labels.length
    private val known = mutable.HashSet.empty[Bits]
    private val all = mutable.ArrayBuffer.empty[Feature]
    private val order = Ordering.by((f: Feature) => (f.cost, f.tie))

    /** Adds the expressions with a new behaviour, cheap ones first, and at most `limit` of them. */
    private def add(candidates: Iterable[(B, () => Array[Long])], limit: Int): Vector[Feature] =
      val out = Vector.newBuilder[Feature]
      var n = 0
      val it = candidates.toVector.map((e, f) => (cost(e), random.nextInt(), e, f)).sortBy(x => (x._1, x._2)).iterator
      while it.hasNext && n < limit do
        val (c, tie, e, f) = it.next()
        val bits = f()
        if known.add(Bits(bits)) then
          val x = Feature(e, c, bits, tie)
          out += x
          all += x
          n += 1
      out.result()
    private def negations(fs: Iterable[Feature]) = fs.collect { case f if !f.e.isInstanceOf[Not] => (Not(f.e): B, () => d.not(f.bits)) }
    private def pairs(xs: Seq[Feature], ys: Seq[Feature]) =
      for x <- xs; y <- ys if !(x eq y); z <- List[(B, () => Array[Long])]((And(x.e, y.e), () => d.and(x.bits, y.bits)),
        (Or(x.e, y.e), () => d.or(x.bits, y.bits))) yield z
    private def cheapest(fs: Iterable[Feature], n: Int) = fs.toVector.sorted(using order).take(n)

    def run(): Result =
      var stage = 1
      def result: Option[Result] =
        val r = combine().map(b => Result(b, 0, stage, all.length))
        stage += 1
        r
      // 1: the letters here and next to here, the position, and their combinations.
      val letters = alphabet.indices.toList.map(l => Tok(l): B)
      val atoms = add((Start :: letters ++ letters.map(Prev(_)) ++ List(Mod(2, 0), Mod(2, 1))).map(e => (e, () => d.value(e))), 1000)
      val literals = atoms ++ add(negations(atoms), 1000)
      val local1 = literals ++ add(pairs(literals, literals), 400 * effort)
      val further = add(local1.map(f => (Prev(f.e): B, () => d.prev(f.bits))), 200 * effort)
      val local = local1 ++ further ++ add(pairs(literals, cheapest(further, 60 * effort)), 300 * effort)
      if dialect.look then
        val keys = cheapest(literals, 14)
        add(for k <- keys; v <- keys; near <- List(true, false) if near || k.cost == 1 yield
          (Look(near, k.e, v.e): B, () => d.look(near, k.bits, v.bits)), 300 * effort)
      result.getOrElse {
        // 2: counts of these, compared with small numbers and with each other.
        val ever = add(cheapest(all, 1200 * effort).map(f => (Ever(f.e): B, () => d.ever(f.bits))), 600 * effort)
        val numbers = (Pos -> d.value(Pos)) :: (if dialect.own then List(Own -> d.value(Own)) else Nil) :::
          cheapest(local.filter(!_.e.isInstanceOf[Not]), 80 * effort).map(f => (Count(f.e), d.count(f.bits))).toList
        def compared(ts: List[(Int, (N, Array[Int]))], k: Int, equal: Boolean): (B, () => Array[Long]) =
          (Cmp(ts.map((c, n) => c -> n._1), k, equal), () => d.compare(ts.map((c, n) => c -> n._2), k, equal))
        val small = numbers.filter(_._1 != Pos).flatMap(n => List(-1, -2, -3).flatMap(k => List(compared(List(1 -> n), k, true), compared(List(1 -> n), k, false))))
        val some = numbers.sortBy(n => cost(n._1)).take(24 * effort).toVector
        val two = for i <- some.indices; j <- some.indices if i != j; (k, equal) <- List((0, true), (0, false), (1, false), (1, true)) if !(k == 0 && equal && i > j) yield
          compared(List(1 -> some(i), -1 -> some(j)), k, equal)
        // Weighted sums of the counts of the letters.
        val weights = if alphabet.length > 4 then Nil else
          val counts = letters.map(l => (Count(l), d.count(d.value(l))): (N, Array[Int]))
          alphabet.indices.foldLeft(List(List.empty[Int]))((ws, _) => ws.flatMap(w => (-2 to 2).map(_ :: w)))
            .filter(w => w.exists(_ > 0) && w.exists(_ < 0) && w.exists(_.abs == 1)).flatMap { w =>
              val ts = w.zip(counts).filter(_._1 != 0)
              (if w.find(_ != 0).get > 0 then List(compared(ts, 0, true)) else Nil) :+ compared(ts, 0, false) }
        val tests0 = add(small ++ two ++ weights, 3000 * effort)
        val tests = ever ++ tests0 ++ add(negations(ever ++ tests0), 3600 * effort)
        result.getOrElse {
          // 3: what these say about earlier positions.
          val mixed = add(pairs(cheapest(literals, 10), cheapest(tests, 400 * effort)), 3000 * effort)
          val base = cheapest(tests ++ mixed, 4000 * effort)
          val again = add(base.map(f => (Ever(f.e): B, () => d.ever(f.bits))) ++ cheapest(base, 600 * effort).flatMap { f =>
            lazy val n = d.count(f.bits)
            (Prev(f.e): B, () => d.prev(f.bits)) :: List(true, false).map(equal =>
              (Cmp(List(1 -> Count(f.e)), -1, equal): B, () => d.compare(List(1 -> n), -1, equal))) } ++
            (if dialect.look then for k <- cheapest(literals, 8); v <- cheapest(tests, 150 * effort) yield
              (Look(true, k.e, v.e): B, () => d.look(true, k.bits, v.bits)) else Nil), 5000 * effort)
          add(negations(again), 5000 * effort)
          result.getOrElse {
            // 4: pairs of the cheap ones, and what they say about earlier positions.
            val both = add(pairs(cheapest(all, 150 * effort), cheapest(all, 150 * effort)), 12000 * effort)
            add(cheapest(both, 6000 * effort).map(f => (Ever(f.e): B, () => d.ever(f.bits))), 4000 * effort)
            result.getOrElse(closest(stage - 1))
          }
        }
      }

    private lazy val target =
      val t = new Array[Long]((m + 63) / 64)
      for w <- 0 until m if labels(w) do t(w >> 6) |= 1L << w
      t
    private def full = { val t = Array.fill((m + 63) / 64)(-1L); if (m & 63) != 0 then t(t.length - 1) = (1L << m) - 1; t }

    /** The features with different values at the last letters, cheap ones first. */
    private def finals: Vector[(Feature, Array[Long])] =
      val seen = mutable.HashSet.empty[Bits]
      all.toVector.sorted(using order).map(f => (f, d.ends(f.bits))).filter((_, x) => seen.add(Bits(x)))

    /** The cheapest conjunction or disjunction that fits. */
    private def combine(): Option[B] =
      val fs = finals
      def inside(x: Array[Long], y: Array[Long]) = x.indices.forall(i => (x(i) & ~y(i)) == 0)
      def minus(x: Array[Long], y: Array[Long]) = Array.tabulate(x.length)(i => x(i) & ~y(i))
      val negative = minus(full, target)
      // A conjunct accepts all positive words and rejects some negative ones; a disjunct is the dual.
      val conjuncts = fs.collect { case (f, x) if inside(target, x) => (f, minus(negative, x)) }
      val disjuncts = fs.collect { case (f, x) if inside(x, target) => (f, x) }
      val a = cover(conjuncts, negative, Int.MaxValue, And(_, _))
      val b = cover(disjuncts, target, a.fold(Int.MaxValue)(_._2), Or(_, _))
      b.orElse(a).map(_._1)

    private def cover(sets: Vector[(Feature, Array[Long])], goal: Array[Long], bound: Int, join: (B, B) => B): Option[(B, Int)] =
      var best = Option.empty[(B, Int)]
      var limit = bound
      var steps = 0
      def go(left: Array[Long], chosen: List[Feature], cost: Int): Unit =
        if left.forall(_ == 0) then
          if chosen.nonEmpty then
            val e = chosen.sorted(using order).map(_.e).reduceLeft(join)
            if cost < limit && !avoid(e) then { best = Some((e, cost)); limit = cost }
        else if chosen.length < 4 then
          // Branch on the word that the fewest sets contain, among the first uncovered ones.
          val open = left.indices.iterator.flatMap(i => Iterator.iterate(left(i))(x => x & (x - 1)).takeWhile(_ != 0)
            .map(x => i * 64 + java.lang.Long.numberOfTrailingZeros(x))).take(12).toVector
          val w = open.minBy(w => sets.count((_, x) => (x(w >> 6) >>> w & 1) != 0))
          val it = sets.iterator.filter((_, x) => (x(w >> 6) >>> w & 1) != 0)
          var more = true
          while more && it.hasNext && steps < 60000 do
            val (f, x) = it.next()
            val c = cost + f.cost + (if chosen.isEmpty then 0 else 1)
            if c >= limit then more = false // the sets are in the order of their costs
            else
              steps += 1
              go(Array.tabulate(left.length)(i => left(i) & ~x(i)), f :: chosen, c)
      go(goal, Nil, 0)
      best

    /** Nothing fits: greedily, a conjunction with few errors. */
    private def closest(stage: Int): Result =
      val fs = finals
      def errors(x: Array[Long]) = x.indices.map(i => java.lang.Long.bitCount(x(i) ^ target(i))).sum
      var (e, x) = fs.filter(f => !avoid(f._1.e)).minByOption((_, x) => errors(x)).getOrElse(fs.head) match { case (f, x) => (f.e, x) }
      var go = true
      for _ <- 0 until 3 if go do
        val (g, y) = fs.map((g, y) => (g, y.indices.map(i => x(i) & y(i)).toArray)).minBy((_, y) => errors(y))
        if errors(y) < errors(x) && !avoid(And(e, g.e)) then { e = And(e, g.e); x = y } else go = false
      Result(e, errors(x), stage, all.length)
