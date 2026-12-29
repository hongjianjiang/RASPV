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
  * at every length; the output and next-symbol readouts. Not covered (Unsupported): Attention selectors,
  * Bilinear selectors over numerical variables (the weight is exp of a variable) or over pos (the weights
  * depend on the bound on positions), averages of coordinates whose denominator is a stream, and rounding. */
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

  private final class Encoder(p: Program, mainFun: String, inVar: String, outVar: String, codes: Map[String, Int]):
    private val locals = mutable.ArrayBuffer.empty[Parameter]
    private val eqs = mutable.ArrayBuffer.empty[Equation]
    private val names = mutable.Set.empty[String]
    private var nonlinear = false
    private var queryValues = 1
    private val kinds = p.kinds
    private val bos: Interpreter.Run = Interpreter.run(p, IndexedSeq.empty)
    private val values = mutable.HashMap.empty[String, V]
    private val selects = mutable.HashMap.empty[String, Op.Select]
    private val indicators = mutable.HashMap.empty[(Expr, Int), Expr]
    private val delays = mutable.HashMap.empty[(String, Int, Int), Expr]
    private val defs = mutable.HashMap.empty[String, Expr]
    private val conditions = mutable.HashMap.empty[Expr, Expr]
    private val counters = mutable.HashMap.empty[(Expr, Option[String]), Expr]
    private var tokenStream: Expr = null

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
        if x == tokenStream && k == 0 then BoolLiteral(false) else BinaryOp(LOp.Eq, x, lit(k))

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
      case BExpr.Bit(v)    => fcmp(coord(v, 0), fconst(Rat.Half), LOp.Ge)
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
          case _: VNum =>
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

    private def accepts(): Expr = p.next match
      case None => fcmp(coord(p.output, 0), fconst(Rat.Half), LOp.Gt)
      case Some(nx) =>
        def logit(col: Int): Frac = nx.terms.foldLeft(fconst(nx.bias(col))) { (acc, t) =>
          values(t.input) match
            case VCat(x, size) =>
              val rows = (0 until size).map(k => t.matrix(k)(col))
              val l = rows.map(_.den).foldLeft(BigInt(1))(lcm)
              var e: Expr = lit(rows.last.num * (l / rows.last.den))
              for k <- (0 until size - 1).reverse do e = ite(eqInt(x, k), lit(rows(k).num * (l / rows(k).den)), e)
              fadd(acc, Frac(e, Mono(l, Nil)))
            case n: VNum =>
              (0 until n.dim).foldLeft(acc) { (a, c) =>
                val m = t.matrix(c)(col)
                if m.isZero then a else fadd(a, fscale(m, n(c)))
              }
        }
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
      val in = Variable(inVar)
      // Codes other than letters (the end of the stream) read as the last letter.
      var token: Expr = lit(p.alphabet.length)
      for (a, i) <- p.alphabet.zipWithIndex.init.reverse do
        token = ite(BinaryOp(LOp.Eq, in, lit(codes(a))), lit(i + 1), token)
      tokenStream = named("token", token)
      values(Program.Token) = VCat(tokenStream, p.alphabet.length + 1)
      values(Program.Pos) = VCat(position, p.positions)
      for op <- p.evaluated do
        op match
          case Op.ElementWise(name, _, output) => values(name) = elementWise(name, output)
          case s: Op.Select                    => selects(s.name) = s
          case Op.Aggregate(name, sels, v)     => values(name) = aggregate(name, sels.map(selects), v)
      val out = accepts()
      val node = Node(mainFun, List(Parameter(inVar, LustreType.Int)), List(Parameter(outVar, LustreType.Bool)),
        locals.toList, Nil, eqs.toList :+ Equation(outVar, out), Nil)
      Encoding(node, nonlinear, locals.length, queryValues)
