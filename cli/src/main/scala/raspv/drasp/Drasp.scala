package raspv.drasp

import java.util.concurrent.ConcurrentHashMap
import scala.collection.mutable

/** D-RASP programs (Huang, Bakalova, Bhattamishra, Merrill and Hahn 2026,
  * "Discovering Interpretable Algorithms by Decompiling Transformers to RASP",
  * arXiv 2602.08857, Sect. 2) and an exact interpreter.
  *
  * A program runs on BOS w at positions 0..N-1, where 0 is BOS and N is at
  * most `positions`. The input variables are `token` (categorical; BOS has
  * index 0, the alphabet follows) and `pos` (categorical, the position).
  *
  *  - element_wise_op computes a variable from variables at the same position.
  *    Its function is given as an expression (Output).
  *  - select is a logit matrix A over the values of a categorical query
  *    variable (at i) and a categorical key variable (at j), with entries in
  *    {-inf} u log Q+. It is given by its form (Logits).
  *  - aggregate averages a variable over j <= i with the softmax of the summed
  *    logits of its selectors (no selector: the uniform average).
  *
  * The output variable o is read as in the translations: project(o, op=[log 4])
  * + project(op=[log 1/2]) is the EOS logit (2o - 1) log 2, which is positive
  * iff o > 1/2 at the last position.
  *
  * With a precision p, every aggregate and element-wise output is rounded down
  * to a multiple of 2^-p: the rounded semantics of their Theorem 2.1, which
  * rounds down (their Remark C.2). The softmax itself is exact: logits are kept
  * as weights exp(logit) (0 for -inf), so the interpreter computes over the
  * rationals. */
final class DraspError(message: String) extends IllegalArgumentException(message)

/** Numerical expressions of element-wise operations, read at one position. */
enum NExpr:
  case Const(value: Rat)
  /** Coordinate `index` of a variable; a categorical variable reads as its one-hot vector. */
  case Coord(variable: String, index: Int)
  /** Coordinate `base + index` of a variable, with a computed index. */
  case CoordAt(variable: String, base: Int, index: NExpr)
  /** The value index of a categorical variable (for `pos`, the position). */
  case Index(variable: String)
  case Sum(terms: List[NExpr])
  case Scale(factor: Rat, arg: NExpr)
  /** 1 if the condition holds, else 0. */
  case Ind(condition: BExpr)

enum BExpr:
  case Const(value: Boolean)
  /** A categorical variable takes the value with this index. */
  case Is(variable: String, index: Int)
  /** Coordinate 0 of a 0/1 variable is at least 1/2. */
  case Bit(variable: String)
  case Ge(left: NExpr, right: NExpr)
  case Eq(left: NExpr, right: NExpr)
  /** An integer argument is congruent to `residue` modulo `modulus`. */
  case Mod(arg: NExpr, modulus: Int, residue: Int)
  case Not(arg: BExpr)
  case And(args: List[BExpr])
  case Or(args: List[BExpr])

/** A piece of a numerical output vector. */
enum Part:
  case Scalar(expr: NExpr)
  /** Every coordinate of a variable (the one-hot vector of a categorical one). */
  case Copy(variable: String)

enum Output:
  case Numerical(parts: List[Part])
  /** A categorical variable with `size` values. */
  case OneHot(size: Int, index: NExpr)

/** A Boolean function of the bits of a query code and a key code. */
enum Score:
  case Const(value: Boolean)
  case QueryBit(index: Int)
  case KeyBit(index: Int)
  case Not(arg: Score)
  case And(args: List[Score])
  case Or(args: List[Score])

/** The forms of logit matrices that the translations produce. */
enum Logits:
  /** Query and key `pos`: logit 0 where k = max(0, q - offset), -inf elsewhere. */
  case Shift(offset: Int)
  /** Query value with position q and key value with position k, each a code
    * as described by Code; beta and gamma are the bits that the codes hold.
    * Rightmost: logit (k + 1) log 2 where k < q and score(beta, gamma), 0 where
    * k = q, -inf elsewhere. Leftmost: -(k + 1) log 2 where k < q and
    * score(beta, gamma), -(q + 1) log 2 where k = q, -inf elsewhere. The bit
    * names only document where the bits come from. */
  case Attention(leftmost: Boolean, queryBits: List[String], keyBits: List[String], score: Score,
      queryByToken: Map[String, Set[Int]] = Map.empty, keyByToken: Map[String, Set[Int]] = Map.empty)

/** The value of the query or key variable of an attention select: digit * T +
  * position for T positions. Without `byToken`, bit c of digit is the bit
  * bits(c). With `byToken`, the bits named there are functions of the token,
  * which hold exactly at the listed token indices (0 is BOS), and digit =
  * token + (number of tokens) * d, where bit c of d is the c-th of the other
  * bits. Coding the token instead of bits that the symbol determines keeps the
  * code small when there are more such bits than symbols. */
object Code:
  def size(bits: List[String], byToken: Map[String, Set[Int]], tokens: Int, positions: Int): BigInt =
    val stored = bits.count(b => !byToken.contains(b))
    (if byToken.isEmpty then BigInt(positions) else BigInt(positions) * tokens) << stored

  /** The position and the bits of a code. */
  def decode(code: Int, bits: List[String], byToken: Map[String, Set[Int]], tokens: Int, positions: Int)
      : (Int, Array[Boolean]) =
    val digit = code / positions
    val (token, rest) = if byToken.isEmpty then (-1, digit) else (digit % tokens, digit / tokens)
    var c = 0
    val values = bits.map { b =>
      byToken.get(b) match
        case Some(holds) => holds.contains(token)
        case None =>
          val v = (rest >> c & 1) == 1
          c += 1
          v
    }.toArray
    (code % positions, values)

enum Op:
  case ElementWise(name: String, inputs: List[String], output: Output)
  case Select(name: String, query: String, key: String, logits: Logits)
  case Aggregate(name: String, selectors: List[String], value: String)

enum Kind:
  case Categorical(size: Int)
  case Numerical(width: Int)

  def dim: Int = this match
    case Categorical(s) => s
    case Numerical(w)   => w

final case class Stats(selects: Int, aggregates: Int, elementWise: Int, layers: Int, width: Int, largest: Int,
    usesPos: Boolean):
  def operations: Int = selects + aggregates + elementWise

final case class Program(alphabet: List[String], positions: Int, ops: List[Op], output: String, source: String = ""):
  lazy val kinds: Map[String, Kind] = Program.check(this)
  lazy val readsPos: Boolean = Program.usesPos(this)
  lazy val symbolIndex: Map[String, Int] = alphabet.zipWithIndex.toMap
  /** The operations as the interpreter runs them: with every chain of conjunctions (disjunctions) merged
    * into one (Program.flatten). */
  lazy val evaluated: List[Op] = ops.map(Program.flatten)
  /** The scores of the attention selects by query and key digit, which the interpreter fills as it needs
    * them (Interpreter.aggregate): a score depends only on the bits of the two codes, which their digits
    * determine (Code). It caches a pure function, so the program remains a value. */
  private[drasp] val scores = ConcurrentHashMap[String, ConcurrentHashMap[java.lang.Long, java.lang.Boolean]]()
  def tokens: List[String] = Program.BosLabel :: alphabet

object Program:
  val BosLabel = "BOS"
  val Token = "token"
  val Pos = "pos"
  /** At most this many scores per select in Program.scores. */
  val MaxScores = 1 << 20

  private def fail(message: String): Nothing = throw DraspError(message)

  /** "1 operation", "2 operations". */
  def count(n: Int, noun: String): String = s"$n $noun${if n == 1 then "" else "s"}"

  def nameOf(op: Op): String = op match
    case Op.ElementWise(n, _, _) => n
    case Op.Select(n, _, _, _)   => n
    case Op.Aggregate(n, _, _)   => n

  /** The variables and selectors an operation reads. */
  def reads(op: Op): List[String] = op match
    case Op.ElementWise(_, inputs, _) => inputs
    case Op.Select(_, q, k, _)        => List(q, k)
    case Op.Aggregate(_, sels, v)     => sels :+ v

  def variables(e: NExpr): Set[String] = e match
    case NExpr.Const(_)          => Set.empty
    case NExpr.Coord(v, _)       => Set(v)
    case NExpr.CoordAt(v, _, i)  => variables(i) + v
    case NExpr.Index(v)          => Set(v)
    case NExpr.Sum(ts)           => ts.flatMap(variables).toSet
    case NExpr.Scale(_, x)       => variables(x)
    case NExpr.Ind(b)            => variables(b)

  def variables(b: BExpr): Set[String] = b match
    case BExpr.Const(_)     => Set.empty
    case BExpr.Is(v, _)     => Set(v)
    case BExpr.Bit(v)       => Set(v)
    case BExpr.Ge(l, r)     => variables(l) ++ variables(r)
    case BExpr.Eq(l, r)     => variables(l) ++ variables(r)
    case BExpr.Mod(x, _, _) => variables(x)
    case BExpr.Not(x)       => variables(x)
    case BExpr.And(xs)      => xs.flatMap(variables).toSet
    case BExpr.Or(xs)       => xs.flatMap(variables).toSet

  def variables(o: Output): Set[String] = o match
    case Output.Numerical(parts) =>
      parts.flatMap { case Part.Scalar(e) => variables(e); case Part.Copy(v) => Set(v) }.toSet
    case Output.OneHot(_, index) => variables(index)

  def scoreBits(s: Score): (Int, Int) = s match
    case Score.Const(_)    => (0, 0)
    case Score.QueryBit(c) => (c + 1, 0)
    case Score.KeyBit(c)   => (0, c + 1)
    case Score.Not(x)      => scoreBits(x)
    case Score.And(xs)     => xs.map(scoreBits).foldLeft((0, 0))((a, b) => (a._1 max b._1, a._2 max b._2))
    case Score.Or(xs)      => xs.map(scoreBits).foldLeft((0, 0))((a, b) => (a._1 max b._1, a._2 max b._2))

  /** Check that names are defined before use and that every read fits the
    * kind of its variable; returns the kind of every variable. */
  def check(p: Program): Map[String, Kind] =
    if p.positions < 1 then fail("a program needs at least one position")
    if p.alphabet.isEmpty || p.alphabet.distinct.length != p.alphabet.length || p.alphabet.exists(_.isEmpty) then
      fail("the alphabet must hold distinct nonempty symbols")
    val kinds = mutable.LinkedHashMap[String, Kind](Token -> Kind.Categorical(p.alphabet.length + 1),
      Pos -> Kind.Categorical(p.positions))
    val selects = mutable.LinkedHashMap.empty[String, Op.Select]
    def kindOf(v: String, where: String): Kind =
      kinds.getOrElse(v, fail(s"$where: undefined variable '$v'"))
    def checkN(e: NExpr, where: String): Unit = e match
      case NExpr.Const(_) =>
      case NExpr.Coord(v, c) =>
        if c < 0 || c >= kindOf(v, where).dim then fail(s"$where: coordinate $c of '$v' is out of range")
      case NExpr.CoordAt(v, _, i) => kindOf(v, where); checkN(i, where)
      case NExpr.Index(v) =>
        kindOf(v, where) match
          case Kind.Categorical(_) =>
          case _ => fail(s"$where: '$v' is not categorical")
      case NExpr.Sum(ts)      => ts.foreach(checkN(_, where))
      case NExpr.Scale(_, x)  => checkN(x, where)
      case NExpr.Ind(b)       => checkB(b, where)
    def checkB(b: BExpr, where: String): Unit = b match
      case BExpr.Const(_) =>
      case BExpr.Is(v, k) =>
        kindOf(v, where) match
          case Kind.Categorical(s) => if k < 0 || k >= s then fail(s"$where: '$v' has no value $k")
          case _ => fail(s"$where: '$v' is not categorical")
      case BExpr.Bit(v) =>
        kindOf(v, where) match
          case Kind.Numerical(w) if w >= 1 =>
          case _ => fail(s"$where: '$v' is not a numerical variable")
      case BExpr.Ge(l, r)     => checkN(l, where); checkN(r, where)
      case BExpr.Eq(l, r)     => checkN(l, where); checkN(r, where)
      case BExpr.Mod(x, m, _) => if m <= 0 then fail(s"$where: modulus $m"); checkN(x, where)
      case BExpr.Not(x)       => checkB(x, where)
      case BExpr.And(xs)      => xs.foreach(checkB(_, where))
      case BExpr.Or(xs)       => xs.foreach(checkB(_, where))
    for op <- p.ops do
      val name = nameOf(op)
      if name.isEmpty || kinds.contains(name) || selects.contains(name) then fail(s"duplicate or empty name '$name'")
      op match
        case Op.ElementWise(_, inputs, output) =>
          inputs.foreach(kindOf(_, name))
          for v <- variables(output) if !inputs.contains(v) do fail(s"$name reads '$v', which is not an input")
          kinds(name) = output match
            case Output.Numerical(parts) =>
              val width = parts.map {
                case Part.Scalar(e) => checkN(e, name); 1
                case Part.Copy(v)   => kindOf(v, name).dim
              }.sum
              if width < 1 then fail(s"$name: empty output")
              Kind.Numerical(width)
            case Output.OneHot(size, index) =>
              if size < 1 then fail(s"$name: a categorical variable needs a value")
              checkN(index, name)
              Kind.Categorical(size)
        case s @ Op.Select(_, q, k, logits) =>
          (kindOf(q, name), kindOf(k, name)) match
            case (Kind.Categorical(qs), Kind.Categorical(ks)) =>
              logits match
                case Logits.Shift(d) =>
                  if d < 0 then fail(s"$name: negative shift")
                  if qs != p.positions || ks != p.positions then fail(s"$name: a shift reads positions")
                case a: Logits.Attention =>
                  val tokens = p.alphabet.length + 1
                  for (side, bits, byToken) <- List(("query", a.queryBits, a.queryByToken),
                      ("key", a.keyBits, a.keyByToken)) do
                    for bit <- byToken.keys if !bits.contains(bit) do fail(s"$name: the $side code has no bit '$bit'")
                    for t <- byToken.values.flatten if t < 0 || t >= tokens do
                      fail(s"$name: token index $t out of range")
                  if BigInt(qs) != Code.size(a.queryBits, a.queryByToken, tokens, p.positions) ||
                      BigInt(ks) != Code.size(a.keyBits, a.keyByToken, tokens, p.positions) then
                    fail(s"$name: the query and key variables do not have the size of their codes")
                  val (nq, nk) = scoreBits(a.score)
                  if nq > a.queryBits.length || nk > a.keyBits.length then
                    fail(s"$name: the score reads a missing bit")
            case _ => fail(s"$name: select needs a categorical query and key")
          selects(name) = s
        case Op.Aggregate(_, sels, v) =>
          for s <- sels if !selects.contains(s) do fail(s"$name: '$s' is not a selector")
          kinds(name) = Kind.Numerical(kindOf(v, name).dim)
    kindOf(p.output, "output") match
      case Kind.Numerical(1) =>
      case _ => fail("the output must be a numerical variable of dimension 1")
    kinds.toMap

  /** The same operation with every conjunction (disjunction) that is an operand of a conjunction
    * (disjunction) merged into it, in conditions and scores, so that the operands keep their order. It
    * computes the same values, and the interpreter stops at the same first false (true) operand without
    * descending through a chain of binary operators: the translations of the largest B-RASP verification
    * instances nest such chains tens of thousands of levels deep. */
  def flatten(op: Op): Op = op match
    case Op.ElementWise(n, inputs, output) => Op.ElementWise(n, inputs, flatten(output))
    case Op.Select(n, q, k, a: Logits.Attention) => Op.Select(n, q, k, a.copy(score = flatten(a.score)))
    case other => other

  private def flatten(o: Output): Output = o match
    case Output.Numerical(parts) =>
      Output.Numerical(parts.map { case Part.Scalar(e) => Part.Scalar(flatten(e)); case c: Part.Copy => c })
    case Output.OneHot(size, index) => Output.OneHot(size, flatten(index))

  private def flatten(e: NExpr): NExpr = e match
    case NExpr.CoordAt(v, b, i) => NExpr.CoordAt(v, b, flatten(i))
    case NExpr.Sum(ts)          => NExpr.Sum(ts.map(flatten))
    case NExpr.Scale(f, x)      => NExpr.Scale(f, flatten(x))
    case NExpr.Ind(b)           => NExpr.Ind(flatten(b))
    case other                  => other

  private def flatten(b: BExpr): BExpr = b match
    case BExpr.Ge(l, r)     => BExpr.Ge(flatten(l), flatten(r))
    case BExpr.Eq(l, r)     => BExpr.Eq(flatten(l), flatten(r))
    case BExpr.Mod(x, m, r) => BExpr.Mod(flatten(x), m, r)
    case BExpr.Not(x)       => BExpr.Not(flatten(x))
    case BExpr.And(xs) =>
      val out = List.newBuilder[BExpr]
      def add(x: BExpr): Unit = x match
        case BExpr.And(ys) => ys.foreach(add)
        case other         => out += flatten(other)
      xs.foreach(add)
      BExpr.And(out.result())
    case BExpr.Or(xs) =>
      val out = List.newBuilder[BExpr]
      def add(x: BExpr): Unit = x match
        case BExpr.Or(ys) => ys.foreach(add)
        case other        => out += flatten(other)
      xs.foreach(add)
      BExpr.Or(out.result())
    case other => other

  private def flatten(s: Score): Score = s match
    case Score.Not(x) => Score.Not(flatten(x))
    case Score.And(xs) =>
      val out = List.newBuilder[Score]
      def add(x: Score): Unit = x match
        case Score.And(ys) => ys.foreach(add)
        case other         => out += flatten(other)
      xs.foreach(add)
      Score.And(out.result())
    case Score.Or(xs) =>
      val out = List.newBuilder[Score]
      def add(x: Score): Unit = x match
        case Score.Or(ys) => ys.foreach(add)
        case other        => out += flatten(other)
      xs.foreach(add)
      Score.Or(out.result())
    case other => other

  /** Drop the operations that the output does not depend on. */
  def prune(p: Program): Program =
    val needed = mutable.Set(p.output)
    for op <- p.ops.reverse if needed.contains(nameOf(op)) do needed ++= reads(op)
    p.copy(ops = p.ops.filter(op => needed.contains(nameOf(op))))

  def usesPos(p: Program): Boolean =
    p.ops.exists(op => reads(op).contains(Pos))

  def stats(p: Program): Stats =
    val kinds = p.kinds
    val depth = mutable.HashMap(Token -> 0, Pos -> 0)
    var (selects, aggregates, elementWise) = (0, 0, 0)
    for op <- p.ops do
      op match
        case Op.ElementWise(n, inputs, _) =>
          elementWise += 1
          depth(n) = inputs.map(depth).maxOption.getOrElse(0)
        case Op.Select(n, q, k, _) =>
          selects += 1
          depth(n) = depth(q) max depth(k)
        case Op.Aggregate(n, sels, v) =>
          aggregates += 1
          depth(n) = 1 + (sels.map(depth) :+ depth(v)).max
    val pos = usesPos(p)
    val variables = kinds.filter((v, _) => v != Pos || pos)
    Stats(selects, aggregates, elementWise, depth(p.output), variables.values.map(_.dim).sum,
      variables.values.map(_.dim).max, pos)

/** Values and evaluation of expressions at one position. */
object Interpreter:
  sealed trait Value:
    def dim: Int
  /** A categorical value: the index of the one-hot coordinate. */
  final case class Cat(index: Int, dim: Int) extends Value
  /** A numerical vector by its nonzero coordinates, in increasing order. */
  final class Vec(val dim: Int, val idx: Array[Int], val vals: Array[Rat]) extends Value:
    def apply(c: Int): Rat =
      val k = java.util.Arrays.binarySearch(idx, c)
      if k >= 0 then vals(k) else Rat.Zero
  /** An aggregate output: nonzero numerators over a common positive
    * denominator, divided (and rounded) when a coordinate is read. */
  final class Avg(val dim: Int, idx: Array[Int], numerators: Array[Rat], denominator: Rat, round: Rat => Rat)
      extends Value:
    private val cache = new Array[Rat](idx.length)
    private def at(k: Int): Rat =
      if cache(k) == null then cache(k) = round(numerators(k) / denominator)
      cache(k)
    def apply(c: Int): Rat =
      val k = java.util.Arrays.binarySearch(idx, c)
      if k >= 0 then at(k) else Rat.Zero
    def entries: Iterator[(Int, Rat)] = idx.indices.iterator.map(k => (idx(k), at(k))).filter(!_._2.isZero)

  private def fail(message: String): Nothing = throw DraspError(message)

  def coord(v: Value, c: Int): Rat =
    if c < 0 || c >= v.dim then fail(s"coordinate $c is out of range")
    v match
      case Cat(k, _) => if k == c then Rat.One else Rat.Zero
      case x: Vec    => x(c)
      case a: Avg    => a(c)

  def index(v: Value): Int = v match
    case Cat(k, _) => k
    case _         => fail("a categorical variable was expected")

  def num(e: NExpr, env: String => Value): Rat = e match
    case NExpr.Const(x)         => x
    case NExpr.Coord(v, c)      => coord(env(v), c)
    case NExpr.CoordAt(v, b, i) => coord(env(v), b + num(i, env).toIntExact)
    case NExpr.Index(v)         => Rat.int(index(env(v)))
    case NExpr.Sum(ts)          => ts.foldLeft(Rat.Zero)((a, t) => a + num(t, env))
    case NExpr.Scale(f, x)      => f * num(x, env)
    case NExpr.Ind(b)           => if bool(b, env) then Rat.One else Rat.Zero

  def bool(b: BExpr, env: String => Value): Boolean = b match
    case BExpr.Const(x)     => x
    case BExpr.Is(v, k)     => index(env(v)) == k
    case BExpr.Bit(v)       => coord(env(v), 0) >= Rat.Half
    case BExpr.Ge(l, r)     => num(l, env) >= num(r, env)
    case BExpr.Eq(l, r)     => num(l, env) == num(r, env)
    case BExpr.Mod(x, m, r) => Math.floorMod(num(x, env).toIntExact, m) == r
    case BExpr.Not(x)       => !bool(x, env)
    case BExpr.And(xs)      => xs.forall(bool(_, env))
    case BExpr.Or(xs)       => xs.exists(bool(_, env))

  def score(s: Score, beta: Array[Boolean], gamma: Array[Boolean]): Boolean = s match
    case Score.Const(x)    => x
    case Score.QueryBit(c) => beta(c)
    case Score.KeyBit(c)   => gamma(c)
    case Score.Not(x)      => !score(x, beta, gamma)
    case Score.And(xs)     => xs.forall(score(_, beta, gamma))
    case Score.Or(xs)      => xs.exists(score(_, beta, gamma))

  /** exp(logit) times a factor that depends only on the selector (0 for -inf), for the query position q
    * and the key position k, where `holds` is the score of the bits of their codes. */
  def weight(logits: Logits, positions: Int, q: Int, k: Int, holds: => Boolean): Rat =
    logits match
      case Logits.Shift(d) => if k == math.max(0, q - d) then Rat.One else Rat.Zero
      case a: Logits.Attention =>
        // Leftmost weights 2^-(k+1) are scaled by 2^positions to stay integers.
        if k == q then if a.leftmost then Rat.pow2(positions - q - 1) else Rat.One
        else if k > q || !holds then Rat.Zero
        else if a.leftmost then Rat.pow2(positions - k - 1)
        else Rat.pow2(k + 1)

  final class Run(val program: Program, val values: Map[String, Array[Value]], val length: Int):
    def at(variable: String, position: Int): Value = values(variable)(position)
    def output: Rat = coord(values(program.output)(length - 1), 0)
    def accepts: Boolean = output > Rat.Half

  def run(p: Program, word: IndexedSeq[String], precision: Option[Int] = None): Run =
    val kinds = p.kinds
    val n = word.length + 1
    if n > p.positions && p.readsPos then
      fail(s"a word of length ${word.length} needs ${n} positions, but the program has ${p.positions}")
    val symbols = p.symbolIndex
    val values = mutable.HashMap.empty[String, Array[Value]]
    val tokens = p.alphabet.length + 1
    values(Program.Token) = Array.tabulate[Value](n) { i =>
      if i == 0 then Cat(0, tokens)
      else Cat(symbols.getOrElse(word(i - 1), fail(s"'${word(i - 1)}' is not in the alphabet")) + 1, tokens)
    }
    values(Program.Pos) = Array.tabulate[Value](n)(Cat(_, p.positions))
    val selects = mutable.HashMap.empty[String, Op.Select]
    val round: Rat => Rat = precision.fold((x: Rat) => x)(p => (x: Rat) => x.floorTo(p))
    for op <- p.evaluated do
      op match
        case Op.ElementWise(name, inputs, output) =>
          val ins = inputs.map(v => v -> values(v)).toMap
          values(name) = Array.tabulate[Value](n) { i =>
            val env: String => Value = v => ins(v)(i)
            output match
              case Output.Numerical(parts) =>
                val idx = mutable.ArrayBuilder.make[Int]
                val vals = mutable.ArrayBuilder.make[Rat]
                def put(c: Int, x: Rat): Unit =
                  val y = round(x)
                  if !y.isZero then { idx += c; vals += y }
                var offset = 0
                for part <- parts do
                  part match
                    case Part.Scalar(e) =>
                      put(offset, num(e, env))
                      offset += 1
                    case Part.Copy(v) =>
                      val x = env(v)
                      x match
                        case Cat(k, _) => put(offset + k, Rat.One)
                        case y: Vec    => for k <- y.idx.indices do put(offset + y.idx(k), y.vals(k))
                        case a: Avg    => for (c, z) <- a.entries do put(offset + c, z)
                      offset += x.dim
                Vec(offset, idx.result(), vals.result())
              case Output.OneHot(size, index) =>
                val k = num(index, env).toIntExact
                if k < 0 || k >= size then fail(s"$name: value $k at position $i is out of range")
                Cat(k, size)
          }
        case s: Op.Select => selects(s.name) = s
        case Op.Aggregate(name, sels, v) =>
          values(name) = aggregate(p, name, sels.map(selects), values, values(v), kinds(v).dim, n, round)
    Run(p, values.toMap, n)

  def accepts(p: Program, word: IndexedSeq[String], precision: Option[Int] = None): Boolean =
    run(p, word, precision).accepts

  private def nonzeros(v: Value): Array[(Int, Rat)] = v match
    case Cat(k, _) => Array((k, Rat.One))
    case x: Vec    => x.idx.indices.map(k => (x.idx(k), x.vals(k))).toArray
    case a: Avg    => a.entries.toArray

  private def aggregate(p: Program, name: String, sels: List[Op.Select], values: collection.Map[String, Array[Value]],
      value: Array[Value], dim: Int, n: Int, round: Rat => Rat): Array[Value] =
    val out = new Array[Value](n)
    val nz = value.map(nonzeros)
    // A dense accumulator; `touched` lists the coordinates in use.
    val acc = Array.fill(dim)(Rat.Zero)
    val marked = new Array[Boolean](dim)
    val touched = mutable.ArrayBuffer.empty[Int]
    def add(c: Int, x: Rat): Unit =
      if !marked(c) then { marked(c) = true; touched += c }
      acc(c) = acc(c) + x
    def snapshot(z: Rat, reset: Boolean): Avg =
      val cs = touched.sorted.filter(c => !acc(c).isZero).toArray
      val avg = Avg(dim, cs, cs.map(acc), z, round)
      if reset then
        for c <- touched do { acc(c) = Rat.Zero; marked(c) = false }
        touched.clear()
      avg
    if sels.isEmpty then
      for i <- 0 until n do
        for (c, x) <- nz(i) do add(c, x)
        out(i) = snapshot(Rat.int(i + 1), reset = false)
    else
      val tokens = p.alphabet.length + 1
      def decoded(s: Op.Select, variable: String, query: Boolean): Array[(Int, Array[Boolean])] =
        values(variable).map(index).map { code =>
          s.logits match
            case Logits.Shift(_) => (code, Array.empty[Boolean])
            case a: Logits.Attention =>
              if query then Code.decode(code, a.queryBits, a.queryByToken, tokens, p.positions)
              else Code.decode(code, a.keyBits, a.keyByToken, tokens, p.positions)
        }
      val queries = sels.map(s => decoded(s, s.query, query = true)).toArray
      val keys = sels.map(s => decoded(s, s.key, query = false)).toArray
      val logits = sels.map(_.logits).toArray
      // The score of a select depends only on the digits of the query and key codes: every select keeps
      // its scores by digits from word to word (Program.scores).
      val memo = sels.map(s => p.scores.computeIfAbsent(s.name, _ => ConcurrentHashMap())).toArray
      def digits(v: String): Array[Long] = values(v).map(x => (index(x) / p.positions).toLong)
      val queryDigits = sels.map(s => digits(s.query)).toArray
      val keyDigits = sels.map(s => digits(s.key)).toArray
      def holds(s: Int, i: Int, j: Int): Boolean = logits(s) match
        case a: Logits.Attention =>
          val key = java.lang.Long.valueOf(queryDigits(s)(i) << 32 | keyDigits(s)(j))
          val known = memo(s).get(key)
          if known != null then known.booleanValue
          else
            val x = score(a.score, queries(s)(i)._2, keys(s)(j)._2)
            if memo(s).size < Program.MaxScores then memo(s).put(key, java.lang.Boolean.valueOf(x))
            x
        case _: Logits.Shift => true
      for i <- 0 until n do
        var z = Rat.Zero
        for j <- 0 to i do
          var w = Rat.One
          var s = 0
          while s < logits.length && !w.isZero do
            w = w * weight(logits(s), p.positions, queries(s)(i)._1, keys(s)(j)._1, holds(s, i, j))
            s += 1
          if !w.isZero then
            z = z + w
            for (c, x) <- nz(j) do add(c, w * x)
        if z.isZero then fail(s"$name: every logit is -inf at position $i")
        out(i) = snapshot(z, reset = true)
    out

/** Collects the operations of a translation. `reserved` names (the source
  * program's) are kept for `claim`; `fresh` names avoid them. */
final class Builder(reserved: Iterable[String]):
  val ops = mutable.ArrayBuffer.empty[Op]
  private val used = mutable.Set[String](Program.Token, Program.Pos)
  private val kept = reserved.toSet

  def fresh(base: String): String =
    val name = Iterator(base).concat(Iterator.from(2).map(k => s"${base}_$k"))
      .find(n => !used.contains(n) && !kept.contains(n)).get
    used += name
    name

  /** A source name, unless it is taken. */
  def claim(name: String): String =
    if used.contains(name) then fresh(name)
    else
      used += name
      name

  def add(op: Op): String =
    ops += op
    Program.nameOf(op)
