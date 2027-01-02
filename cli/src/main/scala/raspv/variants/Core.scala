package raspv.variants

import java.util.IdentityHashMap
import scala.collection.mutable

final class VariantError(message: String) extends RuntimeException(message)

/** The common core of the RASP variants that RASPV reads (Transformer Programs,
  * RASP-L, S-RASP): straight-line causal RASP programs. A vector holds one value
  * per position; position i only depends on positions j <= i. Selectors compare
  * values from finite sets, so every operation is a finite memory or a counter,
  * and `ToCrasp` can express the program in C-RASP.
  *
  * With a BOS token, position 0 is BOS and letter i of a word (from 1) is at
  * position i; without, letter i is at position i - 1. The answer for a word is
  * read at its last position. */
type Value = Long | String

enum Pick:
  /** The matching position nearest to i; i itself has distance = number of
    * matches (Friedman et al., select_closest); position 0 if none matches. */
  case Closest
  /** The leftmost or the rightmost matching position. */
  case First, Last

enum Reduce:
  case Min, Max
  /** Rounded toward zero, as np_rasp's aggr_mean (values must be nonnegative). */
  case Mean

type Pred = (Value, Value) => Boolean // (query, key)

/** A function (MapV.f or a Pred) that can say how it reads numbers with unboundedly many values.
  *
  * known has the possible values of each argument, and None for a number without a bound. The result has for
  * each of these numbers its cuts: constants c1 < ... < cn such that the function does not change while the number
  * stays below c1, between two neighbouring constants, or above cn. It throws VariantError if the function uses such a
  * number for anything else than comparisons with constants. */
trait Cutting:
  def cuts(known: List[Option[List[Value]]]): List[Set[Long]]

sealed trait Vec
object Vec:
  /** The input symbols (and Program.bos at position 0). */
  final class Token extends Vec
  /** The position itself, from 0. */
  final class Pos extends Vec
  /** The position modulo m. */
  final class PosMod(val m: Int) extends Vec
  /** A function of finitely many values, position by position. */
  final class MapV(val args: List[Vec], val f: List[Value] => Value) extends Vec
  /** An integer linear combination, position by position. */
  final class Linear(val terms: List[(Long, Vec)], val const: Long) extends Vec
  final class IfV(val cond: Vec, val yes: Vec, val no: Vec) extends Vec
  /** 1 where e <= 0 (or e = 0), else 0. */
  final class Compare(val e: Vec, val equal: Boolean) extends Vec
  /** The value v(j) at the picked position j <= i (j < i if strict). */
  final class Attend(val pick: Pick, val key: Vec, val query: Vec, val value: Vec, val pred: Pred,
      val strict: Boolean, val default: Option[Value]) extends Vec
  /** The sum of v(j) over the matching positions j <= i. */
  final class Sum(val key: Vec, val query: Vec, val value: Vec, val pred: Pred) extends Vec
  final class Reduced(val op: Reduce, val key: Vec, val query: Vec, val value: Vec, val pred: Pred,
      val default: Long) extends Vec
  /** v(i - n), or the default if there is no such position. */
  final class Shift(val value: Vec, val by: Int, val default: Value) extends Vec

  def const(v: Value): Vec = MapV(Nil, _ => v)

/** alphabet: the symbols of the source program with their C-RASP letters.
  * maxLength: the longest word the program reads; longer words are rejected. */
final case class Program(alphabet: List[(Value, String)], bos: Option[Value], maxLength: Option[Int], accept: Vec):
  val letters: List[String] = alphabet.map(_._2)
  if letters.distinct.length != letters.length then throw VariantError("two symbols have the same letter")
  letters.find(l => !l.matches("[a-z][a-z0-9_]*")).foreach(l =>
    throw VariantError(s"C-RASP letters are lower-case identifiers, not '$l'"))

object Values:
  def num(v: Value): Long = v match
    case n: Long   => n
    case s: String => throw VariantError(s"'$s' is not a number")

/** The reference semantics, straight from the definitions above. With `ahead`, attention sees all positions of
  * the word instead of j <= i. */
final class Interpreter(p: Program, ahead: Boolean = false):
  import Vec.*
  import Values.num
  private val symbol: Map[String, Value] = p.alphabet.map((v, l) => l -> v).toMap

  /** The word is a list of C-RASP letters. The empty word is rejected, as in C-RASP. */
  def accepts(word: Seq[String]): Boolean =
    word.nonEmpty && p.maxLength.forall(word.length <= _) && num(run(word).at(p.accept, last(word))) != 0

  private def last(word: Seq[String]) = if p.bos.isDefined then word.length else word.length - 1

  /** The values on these input symbols, with nothing added. */
  def read(symbols: Seq[Value]): Run = Run(symbols.toIndexedSeq)

  def run(word: Seq[String]): Run =
    Run((p.bos.toList ++ word.map(l => symbol.getOrElse(l, throw VariantError(s"unknown letter '$l'")))).toIndexedSeq)

  final class Run(tokens: IndexedSeq[Value]):
    private val memo = IdentityHashMap[Vec, Array[Option[Value]]]()

    def at(v: Vec, i: Int): Value =
      val row = memo.computeIfAbsent(v, _ => Array.fill(tokens.length)(None))
      row(i).getOrElse { val x = compute(v, i); row(i) = Some(x); x }

    private def matches(k: Vec, q: Vec, pred: Pred, i: Int): List[Int] =
      val x = at(q, i)
      (0 to (if ahead then tokens.length - 1 else i)).filter(j => pred(x, at(k, j))).toList

    private def compute(v: Vec, i: Int): Value = v match
      case _: Token   => tokens(i)
      case _: Pos     => i.toLong
      case m: PosMod  => (i % m.m).toLong
      case m: MapV    => m.f(m.args.map(at(_, i)))
      case l: Linear  => l.terms.map((c, x) => c * num(at(x, i))).sum + l.const
      case c: IfV     => if num(at(c.cond, i)) != 0 then at(c.yes, i) else at(c.no, i)
      case c: Compare =>
        val x = num(at(c.e, i))
        if (if c.equal then x == 0 else x <= 0) then 1L else 0L
      case s: Shift   => if i >= s.by then at(s.value, i - s.by) else s.default
      case a: Attend  =>
        val all = matches(a.key, a.query, a.pred, i)
        val js = if a.strict then all.filter(_ < i) else all
        a.pick match
          case Pick.First => js.headOption.map(at(a.value, _)).getOrElse(a.default.get)
          case Pick.Last  => js.lastOption.map(at(a.value, _)).getOrElse(a.default.get)
          case Pick.Closest =>
            if js.isEmpty then at(a.value, 0)
            else at(a.value, js.minBy(j => if j == i then js.length else math.abs(i - j)))
      case s: Sum     => matches(s.key, s.query, s.pred, i).map(j => num(at(s.value, j))).sum
      case r: Reduced =>
        val xs = matches(r.key, r.query, r.pred, i).map(j => num(at(r.value, j)))
        if xs.isEmpty then r.default
        else r.op match
          case Reduce.Min  => xs.min
          case Reduce.Max  => xs.max
          case Reduce.Mean => xs.sum / xs.length
