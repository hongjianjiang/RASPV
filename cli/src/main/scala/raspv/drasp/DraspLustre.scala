package raspv.drasp

import raspv.lustre.{BinaryOp, BoolLiteral, Equation, Expr, IfThenElse, IntLiteral, LustreType, Node, Not, Parameter,
  Pre, Variable}
import raspv.lustre.{BinaryOperator as LOp}
import scala.collection.mutable

/** D-RASP programs as Lustre nodes for Kind2, without a translation to C-RASP.
  *
  * Instant t of the node reads letter t + 1 of the word and holds the values at position t + 1. BOS
  * (position 0) enters through the initial values, which the interpreter computes on the empty word.
  *
  * The encoding is exact over the rationals and uses integers only. A numerical coordinate is a fraction
  * whose denominator is a positive constant times a product of positive streams. An aggregate keeps, for
  * each value of its query, the running sum of its weights over the prefix and the running sums of its
  * weights times each coordinate of its value; the average is their quotient. The weights of each query
  * value are scaled to integers, which leaves the softmax unchanged. Comparing two fractions multiplies
  * each numerator by the other denominator, so arithmetic stays linear when the denominators agree or are
  * constants; otherwise the node multiplies streams, which `Encoding.nonlinear` reports.
  *
  * Covered: element_wise_op; aggregates without selectors (uniform); aggregates whose selectors are all
  * Bilinear over categorical query and key variables other than pos; aggregates with one Shift selector,
  * which become delays; pos as an unbounded position, so that its Shift selectors and `mod` read the same
  * at every length; aggregates with one Attention selector under the conditions below; the output and
  * next-symbol readouts. Not covered (Unsupported): other uses of Attention selectors, Bilinear selectors over numerical variables (the weight is exp of a variable) or over pos (the weights
  * depend on the bound on positions), averages of coordinates whose denominator is a stream, and rounding.
  *
  * Attention selectors. Position i gives the weight 2^(k+1) (rightmost) or 2^-(k+1) (leftmost) to the positions
  * k < i where the score holds, and 1 or 2^-(i+1) to itself. Let c be the last (first) k < i where the score
  * holds, or i if there is none.
  *
  * Lemma. If a coordinate x of the value is 0 or 1 at every position, its average A at i is greater than 1/2 if
  * x(c) = 1 and less than 1/2 if x(c) = 0.
  * Proof. The weight w of c exceeds the sum R of the other weights: R = 0 if there is no k; rightmost,
  * R <= 1 + the sum of 2^(k+1) over k < c = 2^(c+1) - 1 < w; leftmost, R <= the sum of 2^-(k+1) over
  * c < k <= i = 2^-(c+1) - 2^-(i+1) < w. So A >= w / (w + R) > 1/2, or A <= R / (w + R) < 1/2.
  *
  * So no weights are needed: a latch keeps x(c) for every score over the key that a value of the query leaves
  * (pick). The encoder checks on the program itself that
  *  - the Attention selector is the only selector of its aggregate;
  *  - every coordinate that is read is 0 or 1 by its definition;
  *  - every read compares it with 1/2, or with a constant that no average in [0, 1] can cross (1/2 is the only
  *    other threshold that is right at every length: both bounds in the proof tend to 1/2);
  *  - the codes of the query and the key are pos + T (bits), with every bit at its own power of two, where T is
  *    the number of positions of the program, and only Attention selectors read them.
  * A program is defined on words shorter than T, and T occurs only in these codes and in the width of the one-hot
  * position, so the node describes the programs for all T at once: as above, pos is unbounded. */
object DraspLustre:
  /** A program outside the encoding. */
  final class Unsupported(message: String) extends Exception(message)

  /** The node, whether it multiplies streams, and its size: local streams and the largest number of
    * query values of an aggregate. */
  final case class Encoding(node: Node, nonlinear: Boolean, streams: Int, queryValues: Int)

  /** At most this many (query value, key value) pairs per aggregate. */
  val MaxPairs = 1 << 16

  /** The node `mainFun(inVar: int) returns (outVar: bool)`, where inVar carries the letter codes `codes` (any
    * other code reads as the last letter) and outVar holds iff the program accepts the word read so far. */
  def translate(p: Program, mainFun: String, inVar: String, outVar: String, codes: Map[String, Int]): Encoding =
    Encoder(p, mainFun, inVar, outVar, codes).encode()

  /** The node `mainFun(inVar: int) returns (out_1, ...: bool)` of a program with a symbol output: out_k holds iff
    * its k-th symbol is the output at the position read last. Streams are named d_..., outputs must not be. */
  def translateSymbols(p: Program, mainFun: String, inVar: String, outputs: List[String], codes: Map[String, Int]): Encoding =
    Encoder(p, mainFun, inVar, "", codes).encodeSymbols(outputs)

  /** c times the product of the streams fs (positive integers); c > 0, fs sorted, with repeats. */
  private final case class Mono(c: BigInt, fs: List[String])
  private val OneMono = Mono(BigInt(1), Nil)

  /** num / den, with den > 0. */
  private final case class Frac(num: Expr, den: Mono)

  private sealed trait V
  /** A categorical variable by its index. */
  private final case class VCat(index: Expr, size: Int) extends V
  /** A numerical variable; a coordinate is encoded when it is first read. */
  private final class VNum(val dim: Int, make: Int => Frac) extends V:
    private val made = mutable.HashMap.empty[Int, Frac]
    def apply(c: Int): Frac =
      if c < 0 || c >= dim then throw DraspError(s"coordinate $c is out of range")
      made.get(c) match
        case Some(f) => f
        case None =>
          val f = make(c)
          made(c) = f
          f

  /** An average under one Attention selector, by the value at the chosen position (the lemma above): `bit` says
    * whether coordinate c is 1 there, and `none` whether the chosen position is the current one. From coordinate
    * `own` on, the value is the one-hot position (own = dim if it has none). */
  private final class VPick(val dim: Int, val own: Int, val bit: Int => Expr, val none: () => Expr) extends V

  private final class Encoder(p: Program, mainFun: String, inVar: String, outVar: String, codes: Map[String, Int]):
    private val locals = mutable.ArrayBuffer.empty[Parameter]
    private val eqs = mutable.ArrayBuffer.empty[Equation]
    private val names = mutable.Set.empty[String]
    private var nonlinear = false
    private var queryValues = 1
    private val kinds = p.kinds
    private lazy val bos: Interpreter.Run =
      try Interpreter.run(p, IndexedSeq.empty)
      catch case e: DraspError => fail(s"the program has no value at BOS: ${e.getMessage}")
    private val values = mutable.HashMap.empty[String, V]
    private val selects = mutable.HashMap.empty[String, Op.Select]
    private val indicators = mutable.HashMap.empty[(Expr, Int), Expr]
    private val delays = mutable.HashMap.empty[(String, Int, Int), Expr]
    private val defs = mutable.HashMap.empty[String, Expr]
    private val conditions = mutable.HashMap.empty[Expr, Expr]
    private val counters = mutable.HashMap.empty[(Expr, Option[String]), Expr]
    private var tokenStream: Expr = null
    /** With Attention selectors, 0/1 coordinates are encoded as Boolean streams. */
    private val latched = p.ops.exists { case Op.Select(_, _, _, _: Logits.Attention) => true; case _ => false }
    private lazy val outputs: Map[String, Output] =
      p.evaluated.collect { case Op.ElementWise(n, _, output) => n -> output }.toMap
    /** The query and key codes of Attention selectors, which nothing else may read. */
    private lazy val codeVariables: Set[String] = p.evaluated.collect {
      case Op.Select(_, q, k, _: Logits.Attention) => List(q, k)
    }.flatten.toSet - Program.Pos - Program.Token
    private val bits = mutable.HashMap.empty[(String, Int), Expr]
    private val letterTests = mutable.HashMap.empty[Int, Expr]

    private def fail(message: String): Nothing = throw new Unsupported(message)

    // -- streams -------------------------------------------------------------------------------------

    private def fresh(base: String): String =
      val stem = "d_" + base.map(ch => if ch.isLetterOrDigit || ch == '_' then ch else '_')
      var name = stem
      var k = 1
      while names.contains(name) || name == inVar || name == outVar do
        k += 1
        name = s"${stem}_$k"
      names += name
      name

    private def define(base: String, rhs: Expr, tpe: LustreType = LustreType.Int): Variable =
      recur(base, tpe)(_ => rhs)

    /** A stream whose equation may read the stream itself (under pre). */
    private def recur(base: String, tpe: LustreType = LustreType.Int)(rhs: Variable => Expr): Variable =
      val v = Variable(fresh(base))
      locals += Parameter(v.name, tpe)
      val e = rhs(v)
      defs(v.name) = e
      eqs += Equation(v.name, e)
      v

    /** The expression itself if it is a stream or a literal, else a new stream. */
    private def named(base: String, e: Expr, tpe: LustreType = LustreType.Int): Expr = e match
      case _: Variable | _: IntLiteral | _: BoolLiteral => e
      case _ if litOf(e).isDefined                      => e
      case _                                            => define(base, e, tpe)

    // -- integer and Boolean expressions ------------------------------------------------------------

    private def lit(n: BigInt): Expr =
      if n.signum >= 0 then IntLiteral(n.toString) else BinaryOp(LOp.Sub, IntLiteral("0"), IntLiteral((-n).toString))

    private def litOf(e: Expr): Option[BigInt] = e match
      case IntLiteral(v)                                       => Some(BigInt(v))
      case BinaryOp(LOp.Sub, IntLiteral("0"), IntLiteral(v)) => Some(-BigInt(v))
      case _                                                   => None

    private def plus(a: Expr, b: Expr): Expr = (litOf(a), litOf(b)) match
      case (Some(x), Some(y))                => lit(x + y)
      case (Some(x), _) if x.signum == 0     => b
      case (_, Some(y)) if y.signum == 0     => a
      case (_, Some(y)) if y.signum < 0      => BinaryOp(LOp.Sub, a, lit(-y))
      case _                                 => BinaryOp(LOp.Add, a, b)

    private def times(k: BigInt, a: Expr): Expr =
      if k.signum == 0 then lit(0)
      else if k == 1 then a
      else litOf(a) match
        case Some(x) => lit(k * x)
        case None    => BinaryOp(LOp.Mul, lit(k), a)

    private def mul(a: Expr, b: Expr): Expr = (litOf(a), litOf(b)) match
      case (Some(x), _) => times(x, b)
      case (_, Some(y)) => times(y, a)
      case _ =>
        nonlinear = true
        BinaryOp(LOp.Mul, a, b)

    private def ite(c: Expr, t: Expr, f: Expr, tpe: LustreType = LustreType.Int): Expr = c match
      case BoolLiteral(true)  => t
      case BoolLiteral(false) => f
      case _                  => if t == f then t else define("ite", IfThenElse(c, t, f), tpe)

    private def eqInt(x: Expr, k: BigInt): Expr = litOf(x) match
      case Some(v) => BoolLiteral(v == k)
      case None =>
        // Positions 1..n hold letters, never BOS.
        if x == tokenStream && k == 0 then BoolLiteral(false)
        else if latched && x == tokenStream then letterTest(k.toInt)
        else BinaryOp(LOp.Eq, x, lit(k))

    /** Whether the current letter is letter k (1, 2, ...), read from the input; other codes read as the last one. */
    private def letterTest(k: Int): Expr =
      val n = p.alphabet.length
      def is(l: Int): Expr = BinaryOp(LOp.Eq, Variable(inVar), lit(codes(p.alphabet(l - 1))))
      if k > n then BoolLiteral(false)
      else letterTests.getOrElseUpdate(k, named(s"letter_$k",
        if k < n then is(k) else not(or((1 until n).toList.map(is))), LustreType.Bool))

    /** 1 where the categorical index x equals k, else 0. */
    private def indicator(x: Expr, k: Int): Expr =
      indicators.getOrElseUpdate((x, k), ite(eqInt(x, k), lit(1), lit(0)))

    private def and(xs: List[Expr]): Expr =
      if xs.contains(BoolLiteral(false)) then BoolLiteral(false)
      else xs.filter(_ != BoolLiteral(true)) match
        case Nil  => BoolLiteral(true)
        case list => list.reduce(BinaryOp(LOp.And, _, _))

    private def or(xs: List[Expr]): Expr =
      if xs.contains(BoolLiteral(true)) then BoolLiteral(true)
      else xs.filter(_ != BoolLiteral(false)) match
        case Nil  => BoolLiteral(false)
        case list => list.reduce(BinaryOp(LOp.Or, _, _))

    private def not(x: Expr): Expr = x match
      case BoolLiteral(v) => BoolLiteral(!v)
      case Not(y)         => y
      case _              => Not(x)

    // -- fractions ------------------------------------------------------------------------------------

    private def lcm(a: BigInt, b: BigInt): BigInt = a / a.gcd(b) * b

    private def counts(fs: List[String]): Map[String, Int] = fs.groupMapReduce(identity)(_ => 1)(_ + _)

    /** The least common multiple of two monomials, and the monomials that take each to it. */
    private def common(a: Mono, b: Mono): (Mono, Mono, Mono) =
      val ca = counts(a.fs)
      val cb = counts(b.fs)
      val fs = (ca.keySet ++ cb.keySet).toList.sorted.flatMap(f => List.fill(math.max(ca.getOrElse(f, 0),
        cb.getOrElse(f, 0)))(f))
      val m = Mono(lcm(a.c, b.c), fs)
      (m, quotient(m, a), quotient(m, b))

    /** m / d for a monomial m that d divides. */
    private def quotient(m: Mono, d: Mono): Mono =
      val left = mutable.ArrayBuffer.from(m.fs)
      for f <- d.fs do left -= f
      Mono(m.c / d.c, left.toList)

    private def scaled(m: Mono, e: Expr): Expr = m.fs.foldLeft(times(m.c, e))((acc, f) => mul(acc, Variable(f)))

    private def fconst(r: Rat): Frac = Frac(lit(r.num), Mono(r.den, Nil))
    private def fint(e: Expr): Frac = Frac(e, OneMono)

    private def fadd(a: Frac, b: Frac): Frac =
      if litOf(a.num).contains(BigInt(0)) then b
      else if litOf(b.num).contains(BigInt(0)) then a
      else
        val (m, ka, kb) = common(a.den, b.den)
        Frac(plus(scaled(ka, a.num), scaled(kb, b.num)), m)

    private def fscale(r: Rat, a: Frac): Frac =
      if r.isZero then fconst(Rat.Zero) else Frac(times(r.num, a.num), Mono(a.den.c * r.den, a.den.fs))

    /** a op b for fractions (denominators are positive). */
    private def fcmp(a: Frac, b: Frac, op: LOp): Expr =
      val (_, ka, kb) = common(a.den, b.den)
      val l = scaled(ka, a.num)
      val r = scaled(kb, b.num)
      (litOf(l), litOf(r)) match
        case (Some(x), Some(y)) =>
          BoolLiteral(op match
            case LOp.Ge => x >= y
            case LOp.Gt => x > y
            case LOp.Eq => x == y
            case _      => throw IllegalStateException(op.text))
        case _ => BinaryOp(op, l, r)

    private def intOf(f: Frac, what: String): Expr =
      if f.den == OneMono then f.num else fail(s"$what is not an integer")

    // -- values -------------------------------------------------------------------------------------------

    private def kindOf(v: String): Kind = kinds.getOrElse(v, fail(s"unknown variable $v"))

    private def coord(v: String, c: Int): Frac = values(v) match
      case VCat(x, _) => fint(indicator(x, c))
      case n: VNum    => n(c)
      case _: VPick   => fail(s"$v, an average under an Attention selector, is read other than by comparing " +
        "a coordinate with a constant")

    /** Coordinate c of v is 1, for a coordinate that is 0 or 1 by its definition. */
    private def bitOf(v: String, c: Int): Expr = bits.getOrElseUpdate((v, c), {
      def no: Nothing = fail(s"coordinate $c of $v is not 0 or 1 by its definition")
      values(v) match
        case VCat(x, _) => eqInt(x, c)
        case _ =>
          var at = c
          val part = outputs.get(v) match
            case Some(Output.Numerical(parts)) => parts.find {
                case Part.Scalar(_) => if at == 0 then true else { at -= 1; false }
                case Part.Copy(u) =>
                  val d = kindOf(u).dim
                  if at < d then true else { at -= d; false }
              }
            case _ => no
          part match
            case Some(Part.Scalar(NExpr.Ind(b)))   => named(s"${v}_$c", bool(b), LustreType.Bool)
            case Some(Part.Scalar(NExpr.Const(x))) => if x == Rat.One then BoolLiteral(true)
              else if x.isZero then BoolLiteral(false) else no
            case Some(Part.Copy(u))                => bitOf(u, at)
            case _                                 => no
    })

    private def isBit(v: String, c: Int): Boolean = values(v).isInstanceOf[VCat] || (outputs.get(v) match
      case Some(Output.Numerical(List(Part.Scalar(NExpr.Ind(_))))) => c == 0
      case _                                                    => false)

    /** An average coordinate under an Attention selector, as whether it exceeds 1/2. */
    private def picked(e: NExpr): Option[Expr] = e match
      case NExpr.Coord(v, c) => values(v) match
        case a: VPick =>
          if c >= a.own then fail(s"coordinate $c of $v is the weight of a fixed position")
          Some(a.bit(c))
        case _ => None
      case NExpr.CoordAt(v, b, i) => values(v) match
        case a: VPick =>
          if b != a.own || a.own == a.dim || i != NExpr.Index(Program.Pos) then
            fail(s"$v is read at a computed coordinate other than that of the current position")
          Some(a.none())
        case _ => None
      case _ => None

    /** A >= t, or A <= t if `below`, for such an average A in [0, 1]. */
    private def threshold(above: Expr, t: Rat, below: Boolean): Expr =
      if t == Rat.Half then if below then not(above) else above
      else if !below && t <= Rat.Zero then BoolLiteral(true)
      else if !below && t > Rat.One then BoolLiteral(false)
      else if below && t >= Rat.One then BoolLiteral(true)
      else if below && t < Rat.Zero then BoolLiteral(false)
      else fail(s"an average under an Attention selector is compared with $t, not with 1/2")

    /** Coordinate c of v at positions >= 1 as a numerator over a constant denominator d, and the numerator
      * at BOS over the same d. */
    private def overConstant(v: String, c: Int, what: String): (Expr, BigInt, BigInt) =
      val f = coord(v, c)
      if f.den.fs.nonEmpty then fail(s"$what averages $v, whose coordinate $c has a variable denominator")
      val atBos = Interpreter.coord(bos.at(v, 0), c) * Rat.int(f.den.c)
      if !atBos.isInteger then fail(s"$v at BOS does not fit the denominator of coordinate $c")
      (f.num, f.den.c, atBos.num)

    private def num(e: NExpr): Frac = e match
      case NExpr.Const(x)    => fconst(x)
      case NExpr.Coord(v, c) => coord(v, c)
      case NExpr.CoordAt(v, b, i) =>
        val ix = intOf(num(i), s"the coordinate index into $v")
        val dim = kindOf(v).dim
        values(v) match
          case VCat(x, _) => fint(ite(BinaryOp(LOp.Eq, x, plus(ix, lit(b))), lit(1), lit(0)))
          case _: VPick => coord(v, 0)
          case n: VNum =>
            // Coordinate b + ix, where the base b and the index ix may be negative; the program is well formed
            // only if b + ix is a coordinate, so the last coordinate serves as the default.
            val cs = (0 until dim).map(n(_))
            val m = cs.map(_.den).reduce(common(_, _)._1)
            var acc: Expr = scaled(quotient(m, cs.last.den), cs.last.num)
            for c <- cs.indices.init.reverse do acc = ite(eqInt(ix, c - b), scaled(quotient(m, cs(c).den), cs(c).num), acc)
            Frac(acc, m)
      case NExpr.Index(v) => values(v) match
        case VCat(x, _) => fint(x)
        case _          => fail(s"the index of the numerical variable $v")
      case NExpr.Sum(ts)     => ts.map(num).foldLeft(fconst(Rat.Zero))(fadd)
      case NExpr.Scale(f, x) => fscale(f, num(x))
      case NExpr.Ind(b)      => fint(ite(bool(b), lit(1), lit(0)))

    private def bool(b: BExpr): Expr = b match
      case BExpr.Const(x) => BoolLiteral(x)
      case BExpr.Is(v, k) => values(v) match
        case VCat(x, _) => eqInt(x, k)
        case _          => fail(s"$v is not categorical")
      case BExpr.Bit(v) if values(v).isInstanceOf[VPick] => picked(NExpr.Coord(v, 0)).get
      case BExpr.Bit(v) if latched && isBit(v, 0) => bitOf(v, 0)
      case BExpr.Bit(v)    => fcmp(coord(v, 0), fconst(Rat.Half), LOp.Ge)
      case BExpr.Ge(l, NExpr.Const(t)) if latched && picked(l).isDefined => threshold(picked(l).get, t, below = false)
      case BExpr.Ge(NExpr.Const(t), r) if latched && picked(r).isDefined => threshold(picked(r).get, t, below = true)
      case BExpr.Ge(l, r)  => fcmp(num(l), num(r), LOp.Ge)
      case BExpr.Eq(l, r)  => fcmp(num(l), num(r), LOp.Eq)
      case BExpr.Mod(x, m, r) =>
        val e = intOf(num(x), "the argument of mod")
        litOf(e) match
          case Some(v) => BoolLiteral(v.mod(BigInt(m)) == r)
          case None    => BinaryOp(LOp.Eq, BinaryOp(LOp.Mod, e, lit(m)), lit(r))
      case BExpr.Not(x)  => not(bool(x))
      case BExpr.And(xs) => and(xs.map(bool))
      case BExpr.Or(xs)  => or(xs.map(bool))

    private def elementWise(name: String, output: Output): V = output match
      case Output.Numerical(parts) =>
        val layout = mutable.ArrayBuffer.empty[() => Frac]
        for part <- parts do
          part match
            case Part.Scalar(e) => layout += (() => num(e))
            case Part.Copy(v)   => for c <- 0 until kindOf(v).dim do layout += (() => coord(v, c))
        val coords = layout.toVector
        VNum(coords.length, c => { val f = coords(c)(); Frac(named(s"${name}_$c", f.num), f.den) })
      case Output.OneHot(size, index) =>
        VCat(named(name, intOf(num(index), s"the index of $name")), size)

    // -- counters ----------------------------------------------------------------------------------------

    /** 1 where the condition holds, else 0, as a stream name (None for a constant condition). */
    private def indicatorOf(c: Expr): Option[String] = c match
      case BoolLiteral(_) => None
      case _ =>
        conditions.getOrElseUpdate(c, ite(c, lit(1), lit(0))) match
          case Variable(n) => Some(n)
          case _           => None

    /** e as k0 + the sum of a_I I over 0/1 indicator streams I, if it is one: then an average of e is a
      * combination of counts, as in C-RASP, which helps Kind2 relate it to the counts of a reference. */
    private def linear(e: Expr): Option[(List[(String, BigInt)], BigInt)] =
      val acc = mutable.HashMap.empty[String, BigInt]
      var k0 = BigInt(0)
      def isState(x: Expr): Boolean = x match
        case BinaryOp(LOp.Arrow, _, _) | Pre(_) => true
        case BinaryOp(_, a, b)                => isState(a) || isState(b)
        case IfThenElse(c, a, b)              => isState(c) || isState(a) || isState(b)
        case Not(a)                           => isState(a)
        case _                                => false
      def add(i: String, k: BigInt): Unit = acc(i) = acc.getOrElse(i, BigInt(0)) + k
      def go(x: Expr, k: BigInt): Boolean = litOf(x) match
        case Some(v) => k0 += k * v; true
        case None => x match
          case BinaryOp(LOp.Add, a, b) => go(a, k) && go(b, k)
          case BinaryOp(LOp.Sub, a, b) => go(a, k) && go(b, -k)
          case BinaryOp(LOp.Mul, a, b) => (litOf(a), litOf(b)) match
            case (Some(v), _) => go(b, k * v)
            case (_, Some(v)) => go(a, k * v)
            case _            => false
          case Variable(n) => defs.get(n) match
            case Some(IfThenElse(c, t, f)) if !isState(c) => (litOf(t), litOf(f)) match
              case (Some(tv), Some(fv)) =>
                k0 += k * fv
                if tv != fv then
                  if tv == 1 && fv == 0 then add(n, k * (tv - fv))
                  else indicatorOf(c) match
                    case Some(i) => add(i, k * (tv - fv))
                    case None    => return false
                true
              case _ => false
            case Some(rhs) if !isState(rhs) => go(rhs, k)
            case _                          => false
          case _ => false
      if go(e, BigInt(1)) then Some((acc.toList.filter(_._2.signum != 0).sortBy(_._1), k0)) else None

    /** The number of positions 1..i where cond holds and the indicator stream ind (if any) is 1. */
    private def counter(cond: Expr, ind: Option[String]): Expr =
      counters.getOrElseUpdate((cond, ind), {
        val x: Expr = ind match
          case None    => ite(cond, lit(1), lit(0))
          case Some(i) => ite(cond, Variable(i), lit(0))
        if litOf(x).contains(BigInt(0)) then lit(0)
        else recur("count")(s => BinaryOp(LOp.Arrow, x, plus(Pre(s), x)))
      })

    /** bos + the sum of w(K) (k0 #K + the sum of a_I #(K and I)) over the key tuples K, where #K counts the
      * positions whose keys are K. */
    private def counted(bos: BigInt, keys: List[(Expr, BigInt)], terms: List[(String, BigInt)], k0: BigInt): Expr =
      keys.foldLeft(lit(bos)) { case (acc, (cond, w)) =>
        val inner = terms.foldLeft(times(k0, counter(cond, None))) { case (a, (i, ai)) =>
          plus(a, times(ai, counter(cond, Some(i))))
        }
        plus(acc, times(w, inner))
      }

    // -- aggregates --------------------------------------------------------------------------------------

    /** The position of instant t, t + 1. */
    private lazy val position: Variable =
      recur("position")(v => BinaryOp(LOp.Arrow, lit(1), plus(Pre(v), lit(1))))

    /** A running sum from BOS: init + x at the first instant. */
    private def runningSum(base: String, init: BigInt, x: Expr): Variable =
      recur(base)(s => BinaryOp(LOp.Arrow, plus(lit(init), x), plus(Pre(s), x)))

    private def aggregate(name: String, sels: List[Op.Select], v: String): V =
      val dim = kindOf(v).dim
      sels match
        case Nil => uniform(name, v, dim)
        case List(s) if s.logits.isInstanceOf[Logits.Shift] => shift(name, s, v, dim)
        case List(s @ Op.Select(_, _, _, a: Logits.Attention)) => pick(name, s, a, v, dim)
        case _ if sels.forall(_.logits.isInstanceOf[Logits.Bilinear]) => bilinear(name, sels, v, dim)
        case _ =>
          val forms = sels.map(_.logits.getClass.getSimpleName).distinct.mkString(", ")
          fail(s"$name: selectors of the forms $forms")

    private def uniform(name: String, v: String, dim: Int): V =
      lazy val z = define(s"${name}_z", plus(position, lit(1)))
      VNum(dim, c => {
        val (n, d, b) = overConstant(v, c, name)
        val sum = linear(n) match
          case Some((terms, k0)) => named(s"${name}_s$c", counted(b, List((BoolLiteral(true), BigInt(1))), terms, k0))
          case None              => runningSum(s"${name}_s$c", b, n)
        Frac(sum, Mono(d, List(z.name)))
      })

    private def shift(name: String, s: Op.Select, v: String, dim: Int): V =
      val by = s.logits.asInstanceOf[Logits.Shift].offset
      if s.query != Program.Pos || s.key != Program.Pos then fail(s"${s.name}: a Shift selector not on pos")
      def delayed(stream: Expr, init: BigInt, c: Int): Expr =
        delays.getOrElseUpdate((v, c, by), {
          var cur = stream
          for k <- 1 to by do cur = define(s"${v}_back${k}_$c", BinaryOp(LOp.Arrow, lit(init), Pre(cur)))
          cur
        })
      values(v) match
        case VCat(x, _) =>
          val back = delayed(x, BigInt(Interpreter.index(bos.at(v, 0))), -1)
          VNum(dim, c => fint(indicator(back, c)))
        case _: VNum =>
          VNum(dim, c => {
            val (n, d, b) = overConstant(v, c, name)
            Frac(delayed(n, b, c), Mono(d, Nil))
          })
        case _: VPick => VNum(dim, coord(v, _))

    /** The bits of a query or key code at the current position, if the code is pos + T (token + tokens d) or
      * pos + T d with every bit of d at its own power of two (Code): then pos < T and the digits are those of the
      * code for every T. */
    private def codeBits(sel: String, v: String, names: List[String], byToken: Map[String, Set[Int]]): Int => Expr =
      def no(why: String): Nothing = fail(s"$sel: $v is not a code of bits and the position ($why)")
      val stored = names.filterNot(byToken.contains)
      if v == Program.Pos then
        if names.nonEmpty then no("it is the position alone")
        _ => throw IllegalStateException(v)
      else
        val index = outputs.get(v) match
          case Some(Output.OneHot(_, e)) => e
          case _                         => no("it is not computed by an element-wise operation")
        val terms = mutable.ArrayBuffer.empty[(Rat, NExpr)]
        def flat(k: Rat, e: NExpr): Unit = e match
          case NExpr.Sum(ts)     => ts.foreach(flat(k, _))
          case NExpr.Scale(f, x) => flat(k * f, x)
          case NExpr.Const(x)    => if !(k * x).isZero then no("it adds a constant")
          case other             => terms += ((k, other))
        flat(Rat.One, index)
        val (positions, rest) = terms.toList.partition(_._2 == NExpr.Index(Program.Pos))
        if positions.map(_._1) != List(Rat.One) then no("the position must occur once")
        val (tokens, others) = rest.partition(_._2 == NExpr.Index(Program.Token))
        val t = BigInt(p.positions)
        if tokens.map(_._1) != (if byToken.isEmpty then Nil else List(Rat.int(t))) then no("the factor of the token")
        val unit = if byToken.isEmpty then t else t * (p.alphabet.length + 1)
        val conditions = mutable.HashMap.empty[Int, BExpr]
        for (k, e) <- others do
          val c = stored.indices.find(c => k == Rat.int(unit << c)).getOrElse(no(s"the factor $k"))
          e match
            case NExpr.Ind(b) if !conditions.contains(c) => conditions(c) = b
            case _                                       => no(s"bit $c")
        val exprs = mutable.HashMap.empty[Int, Expr]
        n => exprs.getOrElseUpdate(n, byToken.get(names(n)) match
          case Some(ts) => named(s"${v}_bit$n", or(ts.toList.sorted.map(eqInt(tokenStream, _))), LustreType.Bool)
          case None => conditions.get(stored.indexOf(names(n))) match
            case Some(b) => named(s"${v}_bit$n", bool(b), LustreType.Bool)
            case None    => BoolLiteral(false))

    private def simplified(s: Score, query: Int => Option[Boolean]): Score = s match
      case Score.QueryBit(c) => query(c).fold(s)(Score.Const(_))
      case Score.Not(x) => simplified(x, query) match
        case Score.Const(b) => Score.Const(!b)
        case Score.Not(y)   => y
        case y              => Score.Not(y)
      case Score.And(xs) => junction(xs.map(simplified(_, query)), unit = true)
      case Score.Or(xs)  => junction(xs.map(simplified(_, query)), unit = false)
      case _ => s

    private def junction(xs: List[Score], unit: Boolean): Score =
      if xs.contains(Score.Const(!unit)) then Score.Const(!unit)
      else xs.filter(_ != Score.Const(unit)).distinct match
        case Nil     => Score.Const(unit)
        case List(x) => x
        case ys      => if unit then Score.And(ys) else Score.Or(ys)

    private def queryBitsOf(s: Score): Set[Int] = s match
      case Score.QueryBit(c) => Set(c)
      case Score.Not(x)      => queryBitsOf(x)
      case Score.And(xs)     => xs.foldLeft(Set.empty[Int])(_ ++ queryBitsOf(_))
      case Score.Or(xs)      => xs.foldLeft(Set.empty[Int])(_ ++ queryBitsOf(_))
      case _                 => Set.empty

    /** An aggregate with one Attention selector, by the value at the chosen position: for every score over the key
      * bits that the query bits leave, latches keep whether a position before the current one has it (found) and
      * the coordinates of the value at the last (first) such position. */
    private def pick(name: String, s: Op.Select, a: Logits.Attention, v: String, dim: Int): V =
      val query = codeBits(s.name, s.query, a.queryBits, a.queryByToken)
      val key = codeBits(s.name, s.key, a.keyBits, a.keyByToken)
      // The one-hot position, if the value has one, comes last, so the other coordinates do not depend on T.
      val own = values(v) match
        case VCat(_, _) => if v == Program.Pos then 0 else dim
        case _ => outputs.get(v) match
          case Some(Output.Numerical(parts)) =>
            val at = parts.indexOf(Part.Copy(Program.Pos))
            if at >= 0 && at != parts.length - 1 then fail(s"$name: $v holds the position before other coordinates")
            if at < 0 then dim else dim - p.positions
          case _ => fail(s"$name averages $v, which is not 0 or 1 by its definition")
      val atBos = Code.decode(Interpreter.index(bos.at(s.key, 0)), a.keyBits, a.keyByToken, p.alphabet.length + 1,
        p.positions)._2
      def holds(x: Score): Expr = x match
        case Score.Const(b)    => BoolLiteral(b)
        case Score.KeyBit(c)   => key(c)
        case Score.QueryBit(_) => throw IllegalStateException(name)
        case Score.Not(y)      => not(holds(y))
        case Score.And(ys)     => and(ys.map(holds))
        case Score.Or(ys)      => or(ys.map(holds))
      final class Latch(score: Score, k: Int):
        private val first = Interpreter.score(score, Array.empty, atBos)
        private lazy val hit = named(s"${name}_hit$k", holds(score), LustreType.Bool)
        lazy val found: Expr =
          if score == Score.Const(false) then BoolLiteral(false)
          else recur(s"${name}_found$k", LustreType.Bool)(f =>
            BinaryOp(LOp.Arrow, BoolLiteral(first), or(List(Pre(hit), Pre(f)))))
        private val kept = mutable.HashMap.empty[Int, Expr]
        /** Coordinate c at the chosen position before the current one; false if there is none. */
        def value(c: Int): Expr = kept.getOrElseUpdate(c,
          if score == Score.Const(false) then BoolLiteral(false)
          else
            val now = bitOf(v, c)
            val start = BoolLiteral(first && Interpreter.coord(bos.at(v, 0), c) == Rat.One)
            recur(s"${name}_value${k}_$c", LustreType.Bool)(f => BinaryOp(LOp.Arrow, start,
              if a.leftmost then IfThenElse(Pre(found), Pre(f), and(List(Pre(hit), pre(now))))
              else IfThenElse(Pre(hit), pre(now), Pre(f)))))
      def pre(x: Expr): Expr = x match
        case BoolLiteral(_) => x
        case _              => Pre(x)
      // The latches, by the score that is left, and the decisions on query bits that lead to them.
      val latches = mutable.LinkedHashMap.empty[Score, Latch]
      enum Tree:
        case Leaf(latch: Latch)
        case Test(condition: Expr, yes: Tree, no: Tree)
      val trees = mutable.HashMap.empty[Score, Tree]
      def tree(x: Score): Tree = trees.getOrElseUpdate(x, queryBitsOf(x).minOption match
        case None =>
          if latches.size + trees.size > MaxPairs then fail(s"$name: more than $MaxPairs query values")
          Tree.Leaf(latches.getOrElseUpdate(x, Latch(x, latches.size)))
        case Some(c) =>
          def set(b: Boolean) = tree(simplified(x, d => Option.when(d == c)(b)))
          Tree.Test(query(c), set(true), set(false)))
      // Bits that the token gives are set letter by letter, so that only the valuations of letters count.
      val byLetter = (1 to p.alphabet.length).toList.groupBy(t => simplified(a.score, d =>
        a.queryByToken.get(a.queryBits(d)).map(_.contains(t)))).toList.sortBy(_._2.head).map((x, ts) => (ts, tree(x)))
      queryValues = math.max(queryValues, latches.size)
      def read(f: Latch => Expr): Expr =
        val done = java.util.IdentityHashMap[Tree, Expr]()
        def go(t: Tree): Expr =
          if !done.containsKey(t) then done.put(t, t match
            case Tree.Leaf(l)       => f(l)
            case Tree.Test(c, y, n) => ite(c, go(y), go(n), LustreType.Bool))
          done.get(t)
        byLetter.init.foldRight(go(byLetter.last._2)) { case ((ts, t), rest) =>
          ite(named(s"${name}_letters", or(ts.map(eqInt(tokenStream, _))), LustreType.Bool), go(t), rest, LustreType.Bool)
        }
      lazy val found = named(s"${name}_found", read(_.found), LustreType.Bool)
      val chosen = mutable.HashMap.empty[Int, Expr]
      VPick(dim, own, c => chosen.getOrElseUpdate(c,
        named(s"${name}_$c", or(List(read(_.value(c)), and(List(not(found), bitOf(v, c))))), LustreType.Bool)),
        () => not(found))

    /** A categorical variable other than pos, as (index stream, size, index at BOS). */
    private def categorical(v: String, sel: String): (Expr, Int, Int) =
      if v == Program.Pos then fail(s"$sel: a Bilinear selector on pos")
      values(v) match
        case VCat(x, size) => (x, size, Interpreter.index(bos.at(v, 0)))
        case _             => fail(s"$sel: a Bilinear selector on the numerical variable $v")

    private def tuples(sizes: List[Int]): List[List[Int]] =
      sizes.foldRight(List(List.empty[Int]))((n, rest) => (0 until n).toList.flatMap(k => rest.map(k :: _)))

    /** f of the tuple of values that the streams hold, as nested if-then-else. */
    private def select(streams: List[Expr], sizes: List[Int], f: List[Int] => Expr, prefix: List[Int] = Nil): Expr =
      streams match
        case Nil => f(prefix.reverse)
        case x :: rest =>
          val n = sizes.head
          var acc = select(rest, sizes.tail, f, (n - 1) :: prefix)
          for k <- (0 until n - 1).reverse do acc = ite(eqInt(x, k), select(rest, sizes.tail, f, k :: prefix), acc)
          acc

    private def bilinear(name: String, sels: List[Op.Select], v: String, dim: Int): V =
      val qs = sels.map(s => categorical(s.query, s.name))
      val ks = sels.map(s => categorical(s.key, s.name))
      val qTuples = tuples(qs.map(_._2))
      val kTuples = tuples(ks.map(_._2))
      if qTuples.length.toLong * kTuples.length > MaxPairs then
        fail(s"$name: ${qTuples.length} query values times ${kTuples.length} key values")
      queryValues = math.max(queryValues, qTuples.length)
      val logits = sels.map(_.logits.asInstanceOf[Logits.Bilinear])
      val weight = mutable.HashMap.empty[(List[Int], List[Int]), Rat]
      def w(q: List[Int], k: List[Int]): Rat = weight.getOrElseUpdate((q, k),
        logits.indices.foldLeft(Rat.One) { (acc, s) =>
          val b = logits(s)
          acc * Rat.exp(Interpreter.bilinearLogit(b, Interpreter.Cat(q(s), qs(s)._2), Interpreter.Cat(k(s), ks(s)._2)),
            b.digits)
        })
      // Integer weights for each query value: times the common denominator, divided by the common factor.
      val ints: Map[List[Int], Map[List[Int], BigInt]] = qTuples.map { q =>
        val ws = kTuples.map(k => k -> w(q, k))
        val l = ws.map(_._2.den).foldLeft(BigInt(1))(lcm)
        val scaledWs = ws.map((k, x) => k -> (x * Rat.int(l)).num)
        val g = scaledWs.map(_._2).foldLeft(BigInt(0))(_.gcd(_))
        if g.signum == 0 then fail(s"$name: every weight is 0")
        q -> scaledWs.map((k, x) => k -> x / g).toMap
      }.toMap
      val keyStreams = ks.map(_._1)
      val keySizes = ks.map(_._2)
      val bosKey = ks.map(_._3)
      val queryStreams = qs.map(_._1)
      val querySizes = qs.map(_._2)
      // The key tuples that positions 1..i can hold (the token is BOS only at position 0), by condition.
      lazy val keyConds: List[(List[Int], Expr)] = kTuples.filter(k => keyStreams.zip(k).forall((x, kv) =>
        !(x == tokenStream && kv == 0))).map(k => k -> and(keyStreams.zip(k).map((x, kv) => eqInt(x, kv))))
      def weighted(q: List[Int]): List[(Expr, BigInt)] = keyConds.map((k, cond) => (cond, ints(q)(k)))
      lazy val zs: Map[List[Int], Expr] = qTuples.map { q =>
        q -> named(s"${name}_z${q.mkString("_")}", counted(ints(q)(bosKey), weighted(q), Nil, BigInt(1)))
      }.toMap
      lazy val z: Expr = named(s"${name}_z", select(queryStreams, querySizes, q => zs(q)))
      VNum(dim, c => {
        val (sums, d): (Map[List[Int], Expr], BigInt) = values(v) match
          case VCat(x, _) =>
            val hit = Interpreter.index(bos.at(v, 0)) == c
            // The indicator of value c as counted terms: a stream, or a constant (1 where every letter has the
            // value c, such as the token of a one-letter alphabet; 0 where none has).
            val (terms, k0) = indicator(x, c) match
              case Variable(i) => (List((i, BigInt(1))), BigInt(0))
              case constant    => (Nil, litOf(constant).getOrElse(fail(s"$name: the values of $v")))
            (qTuples.map { q =>
              val bosTerm = if hit then ints(q)(bosKey) else BigInt(0)
              q -> (if terms.isEmpty && k0.signum == 0 then lit(bosTerm)
                else named(s"${name}_n${q.mkString("_")}_$c", counted(bosTerm, weighted(q), terms, k0)))
            }.toMap, BigInt(1))
          case _ =>
            val (n, d, b) = overConstant(v, c, name)
            (qTuples.map { q =>
              q -> (linear(n) match
                case Some((terms, k0)) =>
                  named(s"${name}_n${q.mkString("_")}_$c", counted(ints(q)(bosKey) * b, weighted(q), terms, k0))
                case None =>
                  val contrib = select(keyStreams, keySizes, k => times(ints(q)(k), n))
                  runningSum(s"${name}_n${q.mkString("_")}_$c", ints(q)(bosKey) * b, contrib))
            }.toMap, d)
        val zName = z match
          case Variable(n) => n
          case other       => define(s"${name}_z", other).name
        Frac(named(s"${name}_n$c", select(queryStreams, querySizes, q => sums(q))), Mono(d, List(zName)))
      })

    // -- readout ---------------------------------------------------------------------------------------

    private def project(terms: List[Projection], bias: Vector[Rat], col: Int): Frac = terms.foldLeft(fconst(bias(col))) { (acc, t) =>
      values(t.input) match
        case VCat(x, size) =>
          val rows = (0 until size).map(k => t.matrix(k)(col))
          val l = rows.map(_.den).foldLeft(BigInt(1))(lcm)
          var e: Expr = lit(rows.last.num * (l / rows.last.den))
          for k <- (0 until size - 1).reverse do e = ite(eqInt(x, k), lit(rows(k).num * (l / rows(k).den)), e)
          fadd(acc, Frac(e, Mono(l, Nil)))
        case _: VPick => coord(t.input, 0); acc
        case n: VNum =>
          (0 until n.dim).foldLeft(acc) { (a, c) =>
            val m = t.matrix(c)(col)
            if m.isZero then a else fadd(a, fscale(m, n(c)))
          }
    }

    /** For every output symbol, whether it is the output: its logit is larger than every other one. The logits are
      * first multiplied by one positive constant, which keeps their order, so that the coefficients are small. */
    private def largest(s: SymbolOutput): List[Expr] =
      val entries = (s.bias ++ s.terms.flatMap(_.matrix.flatten)).filter(!_.isZero)
      val unit =
        if entries.isEmpty then Rat.One
        else
          val den = entries.map(_.den).foldLeft(BigInt(1))(lcm)
          Rat(den, entries.map(x => x.num.abs * (den / x.den)).reduce(_ gcd _))
      val terms = s.terms.map(t => t.copy(matrix = t.matrix.map(_.map(_ * unit))))
      val bias = s.bias.map(_ * unit)
      val logits = s.outputs.zipWithIndex.map { (x, c) =>
        val f = project(terms, bias, c)
        Frac(named(s"logit_$x", f.num), f.den)
      }
      logits.indices.toList.map(i =>
        and(logits.indices.toList.filter(_ != i).map(j => fcmp(logits(i), logits(j), LOp.Gt))))

    private def accepts(): Expr = p.next match
      case None if p.symbols.isDefined => fail("the program gives a symbol at every position; it does not accept words")
      case None if latched && values(p.output).isInstanceOf[VPick] => picked(NExpr.Coord(p.output, 0)).get
      case None if latched && isBit(p.output, 0) => bitOf(p.output, 0)
      case None => fcmp(coord(p.output, 0), fconst(Rat.Half), LOp.Gt)
      case Some(nx) =>
        def logit(col: Int): Frac = project(nx.terms, nx.bias, col)
        val symbols = p.alphabet :+ nx.end
        val now = symbols.map(s => s -> named(s"allowed_$s", fcmp(logit(nx.column(s)), fconst(Rat.Zero), LOp.Gt),
          LustreType.Bool)).toMap
        val before = p.alphabet.map { a =>
          val atBos = bos.logit(0, nx.column(a)).signum > 0
          a -> define(s"allowed_before_$a", BinaryOp(LOp.Arrow, BoolLiteral(atBos), Pre(now(a))), LustreType.Bool)
        }.toMap
        val in = Variable(inVar)
        val letterOk = named("letter_allowed", or(p.alphabet.map(a =>
          and(List(BinaryOp(LOp.Eq, in, lit(codes(a))), before(a))))), LustreType.Bool)
        val prefixOk = recur("prefix_allowed", LustreType.Bool)(s =>
          BinaryOp(LOp.Arrow, letterOk, BinaryOp(LOp.And, Pre(s), letterOk)))
        and(List(prefixOk, now(nx.end)))

    def encode(): Encoding =
      operations()
      node(List(Parameter(outVar, LustreType.Bool)), List(accepts()))

    /** One Boolean output per symbol, named by `outputs`. */
    def encodeSymbols(outputs: List[String]): Encoding =
      operations()
      val s = p.symbols.getOrElse(fail("the program has no symbol output"))
      node(outputs.map(Parameter(_, LustreType.Bool)), largest(s))

    private def operations(): Unit =
      val in = Variable(inVar)
      // Codes other than letters (the end of the stream) read as the last letter.
      var token: Expr = lit(p.alphabet.length)
      for (a, i) <- p.alphabet.zipWithIndex.init.reverse do
        token = ite(BinaryOp(LOp.Eq, in, lit(codes(a))), lit(i + 1), token)
      tokenStream = named("token", token)
      values(Program.Token) = VCat(tokenStream, p.alphabet.length + 1)
      values(Program.Pos) = VCat(position, p.positions)
      for op <- p.evaluated do
        val codesRead = op match
          case Op.Select(_, _, _, _: Logits.Attention) => Nil
          case _                                       => Program.reads(op).filter(codeVariables.contains)
        for v <- codesRead.headOption do
          fail(s"${Program.nameOf(op)} reads $v, the query or key code of an Attention selector")
        op match
          case Op.ElementWise(name, _, _) if codeVariables.contains(name) => ()
          case Op.ElementWise(name, _, output) => values(name) = elementWise(name, output)
          case s: Op.Select                    => selects(s.name) = s
          case Op.Aggregate(name, sels, v)     => values(name) = aggregate(name, sels.map(selects), v)

    private def node(outputs: List[Parameter], values: List[Expr]): Encoding =
      val node = Node(mainFun, List(Parameter(inVar, LustreType.Int)), outputs, locals.toList, Nil,
        eqs.toList ++ outputs.zip(values).map((o, e) => Equation(o.name, e)), Nil)
      Encoding(node, nonlinear, locals.length, queryValues)
