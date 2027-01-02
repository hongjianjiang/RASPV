package raspv.variants

import java.nio.file.{Files, Path}
import scala.collection.immutable.{ListMap, SortedMap}
import scala.collection.mutable

/** The original RASP (Weiss, Goldberg and Yahav, ICML 2021), read as acceptors: a word is
  * accepted by the value of one s-op at its last position.
  *
  * Every s-op becomes a vector of the common core whose value at position i is the value that
  * the s-op has at i when the input ends there. At the last position this is the value of the
  * s-op itself, so an s-op read only there may look at the whole input (length, count). An
  * s-op used at other positions, as a key or a value of a selector, must be causal: its value
  * must not depend on later positions, which `implied` proves from the selectors. What cannot
  * be proved is refused when the output needs it.
  *
  * Numbers are exact rationals, while the original computes with floats. A word on which the
  * original stops with an error (an average of texts, texts and numbers in one s-op, a
  * division by zero, an index out of range) is rejected. */
object Rasp:
  import RaspSyntax.{Expr, Stmt}

  // -- numbers and values -----------------------------------------------------------------------

  final class Q private (val n: BigInt, val d: BigInt) extends Ordered[Q]:
    def +(o: Q) = Q(n * o.d + o.n * d, d * o.d)
    def -(o: Q) = Q(n * o.d - o.n * d, d * o.d)
    def *(o: Q) = Q(n * o.n, d * o.d)
    def /(o: Q) = Q(n * o.d, d * o.n)
    def unary_- = Q(-n, d)
    def compare(o: Q) = (n * o.d).compare(o.n * d)
    def isInt = d == 1
    def floor: BigInt = if n >= 0 then n / d else -((-n + d - 1) / d)
    /** To the nearest integer, ties to even, as Python's round. */
    def round: BigInt =
      val twice = (this * Q(2) + Q(1)).floor
      // twice = floor(2x + 1); x is a tie when 2x + 1 is an even integer.
      val up = Q(twice, 2).floor
      if (this * Q(2)).isInt && !isInt && up % 2 != 0 then up - 1 else up
    override def equals(o: Any) = o match { case q: Q => n == q.n && d == q.d; case _ => false }
    override def hashCode = n.hashCode * 31 + d.hashCode
    override def toString = if isInt then n.toString else s"$n/$d"
  object Q:
    def apply(n: BigInt, d: BigInt = 1): Q =
      if d == 0 then throw PyError("division by zero")
      val g = n.gcd(d) * d.signum
      new Q(n / g, d / g)
    val Zero = Q(0)
    val One = Q(1)

  /** An error of the original interpreter. */
  private[variants] final class PyError(m: String) extends RuntimeException(m)

  enum RV:
    case Str(s: String)
    case Bool(b: Boolean)
    /** float: may be a Python float. */
    case Num(q: Q, float: Boolean)
    /** No value: the original stops with an error. */
    case Err
  import RV.{Str, Bool, Err}

  private[variants] def int(n: BigInt): RV = RV.Num(Q(n), false)
  private[variants] def numeric(v: RV): Option[Q] = v match
    case Bool(b)      => Some(if b then Q.One else Q.Zero)
    case RV.Num(q, _) => Some(q)
    case _            => None
  private[variants] def same(a: RV, b: RV): Boolean = (a, b) match
    case (Str(x), Str(y)) => x == y
    case _                => numeric(a).exists(x => numeric(b).contains(x))
  private[variants] def truthy(v: RV): Boolean = v match
    case Str(s) => s.nonEmpty
    case _      => numeric(v).exists(_ != Q.Zero)

  /** The values of finite vectors in the core. */
  private def enc(v: RV): Value = v match
    case Str(s)                                     => "s" + s
    case Bool(b)                                    => if b then "b1" else "b0"
    case RV.Num(q, false) if q.isInt && q.n.isValidLong => q.n.toLong
    case RV.Num(q, _)                               => s"f${q.n}/${q.d}"
    case Err                                        => "e"
  private def dec(v: Value): RV = v match
    case n: Long   => int(n)
    case s: String => s.head match
      case 's' => Str(s.tail)
      case 'b' => Bool(s == "b1")
      case 'f' => val Array(n, d) = s.tail.split('/'); RV.Num(Q(BigInt(n), BigInt(d)), true)
      case _   => Err

  private[variants] def comparison(op: String, a: RV, b: RV): Boolean =
    def ordered: Int = (a, b) match
      case (Str(x), Str(y)) => java.util.Arrays.compare(x.codePoints.toArray, y.codePoints.toArray)
      case _ => (numeric(a), numeric(b)) match
        case (Some(x), Some(y)) => x.compare(y)
        case _ => throw PyError(s"'$op' between a text and a number")
    op match
      case "==" => same(a, b)
      case "!=" => !same(a, b)
      case "<"  => ordered < 0
      case "<=" => ordered <= 0
      case ">"  => ordered > 0
      case ">=" => ordered >= 0
  private val Comparisons = Set("==", "!=", "<", "<=", ">", ">=")
  private val Flip = Map("==" -> "==", "!=" -> "!=", "<" -> ">", "<=" -> ">=", ">" -> "<", ">=" -> "<=")
  private val Negation = Map("==" -> "!=", "!=" -> "==", "<" -> ">=", "<=" -> ">", ">" -> "<=", ">=" -> "<")

  private[variants] def arithmetic(op: String, a: RV, b: RV): RV =
    if Comparisons(op) then return Bool(comparison(op, a, b))
    def float = (a, b) match
      case (RV.Num(_, x), RV.Num(_, y)) => x || y
      case (RV.Num(_, x), _)            => x
      case (_, RV.Num(_, y))            => y
      case _                            => false
    (op, a, b) match
      case ("+", Str(x), Str(y)) => Str(x + y)
      case ("*", Str(x), _) if numeric(b).exists(_.isInt) && !float => Str(x * numeric(b).get.n.toInt.max(0))
      case ("*", _, Str(_)) if numeric(a).isDefined                 => arithmetic(op, b, a)
      case _ =>
        val (x, y) = (numeric(a), numeric(b)) match
          case (Some(x), Some(y)) => (x, y)
          case _ => throw PyError(s"'$op' on a text")
        op match
          case "+" => RV.Num(x + y, float)
          case "-" => RV.Num(x - y, float)
          case "*" => RV.Num(x * y, float)
          case "/" => RV.Num(x / y, true)
          case "%" => RV.Num(x - y * Q((x / y).floor), float)
          case "^" =>
            if !y.isInt || y.n.abs > 1000 then throw VariantError(s"$x ^ $y: only integer exponents up to 1000 are supported")
            val p = Q(x.n.pow(y.n.abs.toInt), x.d.pow(y.n.abs.toInt))
            if y.n < 0 then RV.Num(Q.One / p, true) else RV.Num(p, float)

  // -- s-ops ---------------------------------------------------------------------------------------

  /** A vector of the core with the values that it can have. */
  private final class Root(val vec: Vec, val dom: Vector[Value])

  /** A linear combination of integer vectors, which are numbered. */
  private final case class Lin(terms: SortedMap[Int, Q], const: Q):
    def +(o: Lin): Lin = Lin((terms.keySet ++ o.terms.keySet).foldLeft(SortedMap.empty[Int, Q]) { (m, a) =>
      val c = terms.getOrElse(a, Q.Zero) + o.terms.getOrElse(a, Q.Zero)
      if c == Q.Zero then m else m.updated(a, c) }, const + o.const)
    def *(k: Q): Lin = if k == Q.Zero then Lin(k) else Lin(terms.map((a, c) => a -> c * k), const * k)
    def -(o: Lin): Lin = this + o * Q(-1)
    def isConst = terms.isEmpty
    /** k with this = k * o */
    def ratio(o: Lin): Option[Q] =
      val k = if o.terms.nonEmpty then terms.get(o.terms.head._1).map(_ / o.terms.head._2)
        else if o.const != Q.Zero then Some(const / o.const) else None
      k.filter(k => this == o * k)
  private object Lin:
    def apply(c: Q): Lin = Lin(SortedMap.empty, c)

  private enum Body:
    /** A function of finite vectors, as a table; no roots for a constant. */
    case Fin(roots: Vector[Root], table: Map[Vector[Value], RV])
    /** n / d with d >= 0 and n = 0 where d = 0; the value is `zero` there. */
    case Number(n: Lin, d: Lin, zero: Q, float: Boolean)
    /** Not supported; an error only if the output needs it. */
    case Bad(reason: String)

  /** late: why the values may depend on later positions; None if they do not.
    * uniform: all positions of a word have the same value.
    * errors, errorsAtEnd: bits that say that the original stops with an error, if they hold
    * at some position, or at the last one. */
  private final case class Meta(late: Option[String], uniform: Boolean, errors: Vector[Vec], errorsAtEnd: Vector[Vec]):
    def ++(o: Meta): Meta = Meta(late.orElse(o.late), uniform && o.uniform, (errors ++ o.errors).distinct,
      (errorsAtEnd ++ o.errorsAtEnd).distinct)
  private val Constant = Meta(None, true, Vector.empty, Vector.empty)

  private final class Sop(val body: Body, val meta: Meta):
    var name = ""
    /** Is it true exactly at this position? */
    var onlyAt: Option[Q] = None
    /** Known at every position, for open s-ops: are the values texts? Are they never 0? */
    var isText = false
    var neverZero = false
    /** c if the value is length + c, at every position. */
    var lengthPlus: Option[Q] = None
    /** Is the value length - 1 - indices, at every position? */
    var mirror = false
    /** The vector only says what the value is at the last position. At other positions it may be another one, and an
      * error there would stop the original too, so operations that can fail need a proof that they do not. */
    def open: Boolean = meta.late.isDefined && !meta.uniform
    def show = if name.isEmpty then "an s-op" else s"the s-op '$name'"

  // -- selectors --------------------------------------------------------------------------------------

  private enum Tree:
    case Cmp(key: Sop, query: Sop, op: String)
    case And(l: Tree, r: Tree)
    case Or(l: Tree, r: Tree)
    case Not(x: Tree)

  /** A selector for a program: comparisons of finite values and of the distance i - j. */
  private enum Test:
    case Const(b: Boolean)
    case And(l: Test, r: Test)
    case Or(l: Test, r: Test)
    case Not(x: Test)
    /** Decided by the distance alone. */
    case Distance(holds: Long => Boolean)
    /** Compares finite values: the key component and the query component (-1: none). */
    case Values(key: Int, query: Int, holds: (RV, RV) => Boolean)
  import Test.{Const, Distance}

  private enum V:
    case Atom(v: RV)
    case ListV(xs: List[V])
    /** Keys as Python compares them: 1, 1.0 and True are the same key. */
    case DictV(xs: ListMap[RV, (RV, V)])
    case Fun(name: String, arity: Int, call: List[V] => V)
    case S(s: Sop)
    case Selector(t: Tree, name: String)
    /** Something that has no meaning for an acceptor, such as an s-op applied to an input. */
    case Unsupported(reason: String)

  private final class Env(parent: Option[Env], reserved: Set[String] = Set.empty):
    val vars = mutable.HashMap.empty[String, V]
    def get(n: String): Option[V] = vars.get(n).orElse(parent.flatMap(_.get(n)))
    def set(n: String, v: V): Unit =
      if reserved(n) || Reserved(n) then throw VariantError(s"RASP reserves the name '$n'")
      vars(n) = v
  private[variants] val Reserved = Set("out", "get", "indices", "True", "False", "tokens_asis", "tokens_str", "tokens_int", "tokens_bool", "tokens_float")

  /** `a b`, `a, b` or `x=( y=)`: the symbols, with their letters in C-RASP. Without letters, the symbols
    * themselves if all of them are letters, else a, b, c, ... */
  def alphabet(text: String): List[(String, String)] =
    val items = text.split("[\\s,]+").filter(_.nonEmpty).toList
    if items.isEmpty then throw VariantError("an empty alphabet")
    val Named = "([a-z][a-z0-9_]*)=(.+)".r
    val out =
      if items.forall(Named.matches) then items.map { case Named(l, s) => (s, l) }
      else if items.forall(_.matches("[a-z][a-z0-9_]*")) then items.map(s => (s, s))
      else if items.length > 26 then throw VariantError("name the letters of more than 26 symbols: x1=( x2=) ...")
      else items.zipWithIndex.map((s, i) => (s, ('a' + i).toChar.toString))
    if out.map(_._1).distinct.length != out.length then throw VariantError("the alphabet has a symbol twice")
    out

  /** label: accept where the output has this value; None: where it is true. */
  def parse(source: String, output: Option[String] = None, label: Option[String] = None, symbols: Option[String] = None,
      maxLength: Option[Int] = None, dir: Path = Path.of(".")): Program =
    Reader(alphabetOf(source, symbols), maxLength, dir).read(source, output, label)

  /** The output at every position, for words of every length. */
  def sequence(source: String, output: Option[String] = None, symbols: Option[String] = None, dir: Path = Path.of(".")): CoreSequence =
    Reader(alphabetOf(source, symbols), None, dir).sequence(source, output)

  private def alphabetOf(source: String, symbols: Option[String]): List[(String, String)] =
    val comment = """(?m)^\s*#\s*alphabet:\s*(\S.*?)\s*$""".r
    alphabet(symbols.orElse(comment.findFirstMatchIn(source).map(_.group(1))).getOrElse(throw VariantError(
      "RASP programs do not name their alphabet: pass --alphabet \"( )\" or write a comment such as # alphabet: ( )")))

  private final class Reader(symbols: List[(String, String)], maxLength: Option[Int], dir: Path):
    import Body.*
    import V.*

    private val MaxFlat = 2000
    private val MaxTable = 200000
    private val MaxRange = 5000

    private def bad(reason: String, m: Meta = Constant): Sop = Sop(Bad(reason), m)
    private def unbounded(what: String) = s"$what has unboundedly many values and is used as a symbol; pass --max-length N to " +
      "verify words up to length N"

    // -- finite vectors --------------------------------------------------------------------------------

    private def constant(v: RV, m: Meta = Constant): Sop = Sop(Fin(Vector.empty, Map(Vector.empty -> v)), m)
    private def constOf(s: Sop): Option[RV] = s.body match
      case Fin(rs, t) if rs.isEmpty => Some(t.head._2)
      case _                        => None
    /** A constant at every position. */
    private def fixedOf(s: Sop): Option[RV] = if s.open then None else constOf(s)

    private enum Kind { case Text, Number, Mixed }
    private def kind(s: Sop): Kind =
      if s.open then (if s.isText then Kind.Text else Kind.Number)
      else s.body match
        case f: Fin =>
          val d = domain(f).filter(_ != Err).map(_.isInstanceOf[Str])
          if !d.contains(true) then Kind.Number else if d.contains(false) then Kind.Mixed else Kind.Text
        case _ => Kind.Number
    /** The result of an operation on open s-ops, if it cannot fail: `ok` for the kinds of the arguments. */
    private def careful(args: Sop*)(ok: List[Kind] => Boolean, text: Boolean = false)(result: => Sop): Sop =
      if !args.exists(_.open) || args.exists(_.body.isInstanceOf[Bad]) then result
      else if !ok(args.map(kind).toList) then
        val s = args.find(_.open).get
        bad(s"${s.show} ${s.meta.late.get}, and an operation on it may be an error at an earlier position", s.meta)
      else
        val r = result
        if r.open then r.isText = text
        r

    private val vecs = java.util.IdentityHashMap[Body, Vec]()
    private def vec(f: Fin): Vec = vecs.computeIfAbsent(f, _ =>
      if f.roots.isEmpty then Vec.const(enc(f.table.head._2))
      else if f.roots.length == 1 && f.table.forall((k, v) => k.head == enc(v)) then f.roots.head.vec
      else tabled(f, enc))
    /** The vector with the value g(v) where f has the value v. A tuple outside the table never occurs. */
    private def tabled(f: Fin, g: RV => Value): Vec =
      val t = f.table.map((k, v) => k.toList -> g(v))
      val other = g(Err)
      if t.values.toSet.size == 1 then Vec.const(t.head._2) else Vec.MapV(f.roots.map(_.vec).toList, xs => t.getOrElse(xs, other))
    private def domain(f: Fin): Vector[RV] = f.table.values.toVector.distinct
    private def root(f: Fin): Root = Root(vec(f), domain(f).map(enc))
    private def fromRoot(r: Root, m: Meta): Sop = finite(Fin(Vector(r), r.dom.map(x => Vector(x) -> dec(x)).toMap), m)

    /** An s-op, unless the original could fail at positions that the acceptor does not see. Texts and
      * numbers in the same s-op are an error of the original. */
    private def finite(f: Fin, m: Meta): Sop =
      val d = domain(f)
      if d.length == 1 && d.head != Err then return constant(d.head, m)
      val (texts, numbers) = (d.exists(_.isInstanceOf[Str]), d.exists(v => numeric(v).isDefined))
      if !texts || !numbers || m.uniform then Sop(f, m)
      else if m.late.isDefined then bad("an s-op that may mix texts and numbers and " + m.late.get, m)
      else
        def seen(p: RV => Boolean): Vec =
          Vec.Attend(Pick.First, tabled(f, v => if p(v) then 1L else 0L), Vec.const(0L), Vec.const(1L), (_, k) => k == 1L, false, Some(0L))
        val both = Vec.MapV(List(seen(_.isInstanceOf[Str]), seen(numeric(_).isDefined)), xs => if xs.forall(_ == 1L) then 1L else 0L)
        Sop(f, m.copy(errorsAtEnd = m.errorsAtEnd :+ both))

    /** Adds the error `e` to an s-op, if the acceptor can see it. */
    private def failing(s: Sop, e: Vec, what: String): Sop =
      val m = s.meta
      if m.late.isEmpty then Sop(s.body, m.copy(errors = (m.errors :+ e).distinct))
      else if m.uniform then Sop(s.body, m.copy(errorsAtEnd = (m.errorsAtEnd :+ e).distinct))
      else bad(s"$what may be an error at a position before the last one, and the s-op ${m.late.get}", m)

    private def tuples(rs: Vector[Root]): Iterator[Vector[Value]] =
      rs.foldLeft(Iterator(Vector.empty[Value]))((it, r) => it.flatMap(t => r.dom.iterator.map(t :+ _)))

    /** A function of finite s-ops, position by position; None if its table would be too large. */
    private def tableOf(args: List[Sop], f: List[RV] => RV): Option[Sop] =
      val m = args.map(_.meta).foldLeft(Constant)(_ ++ _)
      val fins = args.map(_.body).collect { case x: Fin => x }
      if fins.length < args.length then return None
      def size(rs: Vector[Root]) = rs.map(r => BigInt(r.dom.length)).product
      val base = fins.flatMap(_.roots).foldLeft(Vector.empty[Root])((rs, r) => if rs.exists(_.vec eq r.vec) then rs else rs :+ r)
      val flat = size(base) <= MaxFlat
      val own = fins.map(x => if x.roots.isEmpty then None else Some(root(x)))
      val roots = if flat then base else own.flatten.foldLeft(Vector.empty[Root])((rs, r) => if rs.exists(_.vec eq r.vec) then rs else rs :+ r)
      if size(roots) > MaxTable then return None
      def values(t: Vector[Value]): List[RV] =
        if flat then fins.map(x => x.table(x.roots.map(r => t(roots.indexWhere(_.vec eq r.vec)))))
        else fins.zip(own).map((x, o) => o.fold(x.table.head._2)(r => dec(t(roots.indexWhere(_.vec eq r.vec)))))
      var fails = Set.empty[List[Value]]
      var message = ""
      val table = tuples(roots).map { t =>
        val xs = values(t)
        t -> (if xs.contains(Err) then Err
          else try f(xs) catch case e: PyError => { fails += t.toList; message = e.getMessage; Err })
      }.toMap
      val s = finite(Fin(roots, table), m)
      Some(if fails.isEmpty || s.body.isInstanceOf[Bad] then s
        else failing(s, Vec.MapV(roots.map(_.vec).toList, xs => if fails(xs) then 1L else 0L), message))

    private def firstBad(args: Sop*): Option[Sop] = args.find(_.body.isInstanceOf[Bad])

    /** The same for all s-ops; numbers without finitely many values need a length bound. */
    private def pointwise(args: Sop*)(f: List[RV] => RV): Sop =
      val fs = args.map(toFinite).toList
      firstBad(fs*).getOrElse(tableOf(fs, f).getOrElse(bad(s"a table with more than $MaxTable entries")))

    // -- numbers -----------------------------------------------------------------------------------------

    private val atoms = mutable.ArrayBuffer.empty[Vec]
    private val ranges = mutable.ArrayBuffer.empty[(Option[BigInt], Option[BigInt])]
    private def atom(v: Vec, lo: Option[BigInt], hi: Option[BigInt]): Lin =
      atoms += v
      ranges += ((lo, hi))
      Lin(SortedMap(atoms.length - 1 -> Q.One), Q.Zero)

    private val pos = atom(Vec.Pos(), Some(0), maxLength.map(_ - 1))
    private val one = Lin(Q.One)
    /** Counts that are at least 1 at every position. */
    private val positive = mutable.HashSet.empty[Lin]

    private def bounds(l: Lin): (Option[Q], Option[Q]) =
      val (lo, hi) = l.terms.foldLeft((Option(l.const), Option(l.const))) { case ((lo, hi), (a, c)) =>
        val (x, y) = if c > Q.Zero then ranges(a) else ranges(a).swap
        (for s <- lo; t <- x yield s + c * Q(t), for s <- hi; t <- y yield s + c * Q(t))
      }
      (if positive(l) then Some(lo.fold(Q.One)(x => if x > Q.One then x else Q.One)) else lo, hi)
    private def isPositive(l: Lin) = bounds(l)._1.exists(_ > Q.Zero)

    private def lcm(a: BigInt, b: BigInt) = a / a.gcd(b) * b
    private def scale(l: Lin): BigInt = l.terms.values.map(_.d).foldLeft(l.const.d)(lcm)
    private def long(q: Q): Long = if q.n.isValidLong then q.n.toLong else throw VariantError("a number that does not fit in 64 bits")
    private val linears = mutable.HashMap.empty[Lin, Vec]
    /** An integer combination as a vector. */
    private def linear(l: Lin): Vec = linears.getOrElseUpdate(l,
      if l.const == Q.Zero && l.terms.size == 1 && l.terms.head._2 == Q.One then atoms(l.terms.head._1)
      else Vec.Linear(l.terms.toList.map((a, c) => long(c) -> atoms(a)), long(l.const)))

    private def number(n: Lin, d: Lin, zero: Q, float: Boolean, m: Meta): Sop =
      if d.isConst then
        val x = n * (Q.One / d.const)
        if x.isConst then constant(RV.Num(x.const, float), m) else Sop(Number(x, one, Q.Zero, float), m)
      else if n.isConst && n.const == Q.Zero && zero == Q.Zero then constant(RV.Num(Q.Zero, float), m)
      else Sop(Number(n, d, zero, float), m)

    /** The scaled values of a finite s-op as integers; an error counts as 0. */
    private val integers = java.util.IdentityHashMap[Body, Lin]()
    private def asNumber(s: Sop): Option[Number] = s.body match
      case x: Number => Some(x)
      case f: Fin =>
        val d = domain(f).filter(_ != Err)
        val qs = d.flatMap(numeric)
        if qs.length < d.length || qs.isEmpty then None
        else
          val float = d.exists { case RV.Num(_, x) => x; case _ => false }
          val l = integers.computeIfAbsent(f, _ =>
            if qs.distinct.length == 1 && d.length == domain(f).length then Lin(qs.head)
            else
              val k = Q(qs.map(_.d).foldLeft(BigInt(1))(lcm))
              val all = Q.Zero +: qs
              atom(tabled(f, v => long(numeric(v).getOrElse(Q.Zero) * k)), Some((all.min * k).n), Some((all.max * k).n)) * (Q.One / k))
          Some(Number(l, one, Q.Zero, float))
      case _ => None

    /** The bits l <= 0 and l = 0. */
    private val bits = mutable.HashMap.empty[(Lin, Boolean), Sop]
    /** For a sum of nonnegative numbers: is it more than 0? */
    private val nonzero = mutable.HashMap.empty[Int, () => Option[Vec]]
    private def bit(l0: Lin, equal: Boolean, m: Meta): Sop =
      // Equal combinations up to a factor share their bit.
      val k = Q(scale(l0)) / Q((l0.terms.values.map(c => (c * Q(scale(l0))).n) ++ List((l0.const * Q(scale(l0))).n)).foldLeft(BigInt(0))(_.gcd(_)).max(1))
      val l1 = l0 * k
      val l = if equal && l1.terms.headOption.exists(_._2 < Q.Zero) then l1 * Q(-1) else l1
      val (lo, hi) = bounds(l)
      def known(b: Boolean) = constant(Bool(b), m)
      if equal && (lo.exists(_ > Q.Zero) || hi.exists(_ < Q.Zero)) || !equal && lo.exists(_ > Q.Zero) then known(false)
      else if !equal && hi.exists(_ <= Q.Zero) || equal && lo.contains(Q.Zero) && hi.contains(Q.Zero) then known(true)
      else
        val s = bits.getOrElseUpdate((l, equal), {
          def fromBit(v: Vec, holds: Long) =
            Sop(Fin(Vector(Root(v, Vector(0L, 1L))), Map(Vector[Value](0L) -> Bool(holds == 0), Vector[Value](1L) -> Bool(holds == 1))), Constant)
          // c * s + k with one sum s >= 0: s = 0, or s > 0.
          val single = if l.terms.size != 1 then None else
            val (a, c) = l.terms.head
            val t = -l.const / c
            nonzero.get(a).flatMap { some =>
              if (if equal then t == Q.Zero else c > Q.Zero && t.floor == 0) then some().map(fromBit(_, 0))
              else if !equal && c < Q.Zero && t > Q.Zero && t <= Q.One then some().map(fromBit(_, 1))
              else None }
          single.getOrElse(fromBit(Vec.Compare(linear(l), equal), 1))
        })
        Sop(s.body, m)

    /** Compares a number with a constant. */
    private def against(x: Number, op: String, c: Q, m: Meta): Sop =
      val l = x.n - x.d * c
      val s = op match
        case "<=" => bit(l, false, m)
        case "==" => bit(l, true, m)
        case ">=" => bit(l * Q(-1), false, m)
        case "!=" | "<" | ">" => return negate(against(x, Negation(op), c, m))
      if x.d.isConst || isPositive(x.d) then s
      else
        val z = Bool(comparison(op, RV.Num(x.zero, true), RV.Num(c, true)))
        tableOf(List(bit(x.d, false, m), s), xs => if truthy(xs(0)) then z else xs(1)).get
    private def negate(s: Sop): Sop = tableOf(List(s), xs => Bool(!truthy(xs.head))).get

    /** A finite s-op that compares with each of the points as the number does. */
    private def region(x: Number, points: Vector[Q], m: Meta): Option[Sop] =
      val ps = points.distinct.sorted
      if ps.length > 300 then None
      else if ps.isEmpty then Some(constant(RV.Num(Q.Zero, x.float), m))
      else
        // The number of p with p <= x and of p with p < x.
        val count = ps.foldLeft(Vec.const(0L)) { (acc, p) =>
          val (le, lt) = (against(x, "<=", p, m), against(x, "<", p, m))
          Vec.MapV(List(acc, vec(le.body.asInstanceOf[Fin]), vec(lt.body.asInstanceOf[Fin])), xs =>
            Values.num(xs(0)) + (if xs(1) == "b1" then 0L else 1L) + (if xs(2) == "b1" then 0L else 1L)) }
        val table = (0 to 2 * ps.length).map { r =>
          val q = if r == 0 then ps.head - Q.One else if r == 2 * ps.length then ps.last + Q.One
            else if r % 2 == 1 then ps(r / 2) else (ps(r / 2 - 1) + ps(r / 2)) / Q(2)
          Vector[Value](r.toLong) -> (RV.Num(q, x.float): RV) }.toMap
        Some(Sop(Fin(Vector(Root(count, table.keys.map(_.head).toVector)), table), m))

    /** A number with its values as symbols, which needs bounds. */
    private val symbolsOf = java.util.IdentityHashMap[Body, Sop]()
    private def toFinite(s: Sop): Sop = s.body match
      case x: Number =>
        val r = symbolsOf.computeIfAbsent(x, _ =>
          val (kn, kd) = (Q(scale(x.n)), Q(scale(x.d)))
          val (n, d) = (x.n * kn, x.d * kd)
          (bounds(n), bounds(d)) match
            case ((Some(a), Some(b)), (Some(c0), Some(e))) =>
              val c = if c0 < Q.Zero then Q.Zero else c0
              if b.n - a.n >= MaxRange || e.n - c.n >= MaxRange || (b.n - a.n + 1) * (e.n - c.n + 1) > MaxTable then
                bad(s"${s.show} has too many values to be used as a symbol")
              else
                def root(l: Lin, lo: Q, hi: Q) =
                  if l.isConst then None else Some(Root(linear(l), (lo.n to hi.n).map(v => v.toLong: Value).toVector))
                val (rn, rd) = (root(n, a, b), root(d, c, e))
                val table = tuples((rn ++ rd).toVector).map { t =>
                  val p = if rn.isDefined then Q(Values.num(t.head)) else n.const
                  val q = if rd.isDefined then Q(Values.num(t.last)) else d.const
                  t -> (RV.Num(if q == Q.Zero then x.zero else (p / kn) / (q / kd), x.float): RV) }.toMap
                Sop(Fin((rn ++ rd).toVector, table), Constant)
            case _ => bad(unbounded(s.show)))
        val out = Sop(r.body, s.meta)
        out.name = s.name
        out.neverZero = s.neverZero
        out
      case _ => s

    private def add(a: Number, b: Number, m: Meta): Option[Sop] =
      if a.d == b.d then Some(number(a.n + b.n, a.d, a.zero + b.zero, a.float || b.float, m))
      else if b.d.isConst && b.n.isConst then Some(number(a.n + a.d * b.n.const, a.d, a.zero + b.n.const, true, m))
      else if a.d.isConst && a.n.isConst then add(b, a, m)
      else None
    private def times(a: Number, k: Q, m: Meta, float: Boolean): Sop = number(a.n * k, a.d, a.zero * k, a.float || float, m)

    private def multiply(l: Sop, r: Sop, a: Number, b: Number, m: Meta): Option[Sop] =
      def cancel(a: Number, b: Number): Option[Sop] = // k * d * (n / d)
        if a.d.isConst then a.n.ratio(b.d).map(k => number(b.n * k, one, Q.Zero, true, m)) else None
      def cases(f: Sop, b: Number): Option[Sop] = f.body match
        case x: Fin if b.d.isConst && domain(x).length <= 32 =>
          val qs = domain(x).map(v => numeric(v).getOrElse(Q.Zero)).distinct
          val k = Q(scale(b.n)) * Q(qs.map(_.d).foldLeft(BigInt(1))(lcm))
          val sum = qs.filter(_ != Q.Zero).foldLeft(Lin(Q.Zero)) { (s, q) =>
            s + choose(tabled(x, v => if numeric(v).getOrElse(Q.Zero) == q then 1L else 0L), b.n * q * k, Lin(Q.Zero)) }
          Some(number(sum * (Q.One / k), one, Q.Zero, true, m))
        case _ => None
      if a.d.isConst && a.n.isConst then Some(times(b, a.n.const, m, a.float))
      else if b.d.isConst && b.n.isConst then Some(times(a, b.n.const, m, b.float))
      else cancel(a, b).orElse(cancel(b, a)).orElse(cases(l, b)).orElse(cases(r, a))

    /** The integer combination y where the bit is 1, else n. */
    private def choose(c: Vec, y: Lin, n: Lin): Lin =
      if y == n then y
      else
        val ((a, b), (d, e)) = (bounds(y), bounds(n))
        atom(Vec.IfV(c, linear(y), linear(n)), for x <- a; z <- d yield (x.n min z.n), for x <- b; z <- e yield (x.n max z.n))

    private def divide(a: Number, b: Number, m: Meta): Option[Sop] =
      if b.d.isConst && b.n.isConst then
        if b.n.const == Q.Zero then None else Some(times(a, Q.One / b.n.const, m, true))
      else if bounds(b.n)._2.exists(_ < Q.Zero) then divide(Number(a.n * Q(-1), a.d, -a.zero, a.float), Number(b.n * Q(-1), b.d, -b.zero, b.float), m)
      else if !bounds(b.n)._1.exists(_ >= Q.Zero) then None
      else
        val fine = b.d.isConst || isPositive(b.d)
        val top = if a.d == b.d && fine then Some(a.n)
          else if a.d.isConst && a.n.isConst && (fine || b.zero == Q.Zero) then Some(b.d * a.n.const)
          else None
        top.map { n =>
          val s = number(n, b.n, Q.Zero, true, m)
          if isPositive(b.n) then s
          else failing(s, tabled(bit(b.n, true, m).body.asInstanceOf[Fin], v => if truthy(v) then 1L else 0L), "a division by zero")
        }

    private def modulo(a: Number, k: Q, m: Meta): Option[Sop] =
      // Only the position and finite numbers have a remainder that the core can follow.
      if !k.isInt || k.n <= 0 || !k.n.isValidInt || !a.d.isConst || !a.n.const.isInt then None
      else
        val parts = a.n.terms.toList.map { (i, c) =>
          if !c.isInt then None
          else atoms(i) match
            case _: Vec.Pos => Some((c, Root(Vec.PosMod(k.n.toInt), (0 until k.n.toInt).map(v => v.toLong: Value).toVector)))
            case v: Vec.MapV =>
              val (Some(lo), Some(hi)) = ranges(i): @unchecked
              if hi - lo >= MaxRange then None
              else Some((c, Root(v, (lo to hi).map(x => x.toLong: Value).toVector)))
            case _ => None }
        if parts.exists(_.isEmpty) || parts.flatten.map(p => BigInt(p._2.dom.length)).product > MaxTable then None
        else
          val (cs, rs) = parts.flatten.unzip
          Some(finite(Fin(rs.toVector, tuples(rs.toVector).map(t =>
            t -> arithmetic("%", RV.Num(cs.zip(t).map((c, v) => c * Q(Values.num(v))).foldLeft(a.n.const)(_ + _), a.float), int(k.n))).toMap), m))

    // -- operations, position by position ---------------------------------------------------------------------

    private def truth(s: Sop): Sop = s.body match
      case x: Number => against(x, "!=", Q.Zero, s.meta)
      case _: Bad    => s
      case _         =>
        val r = tableOf(List(s), xs => Bool(truthy(xs.head))).get
        r.onlyAt = s.onlyAt
        r

    private def binary(op: String, l: Sop, r: Sop): Sop =
      val s = checked(op, l, r)
      if op == "+" || op == "-" then
        for c <- l.lengthPlus do
          for d <- fixedOf(r).flatMap(numeric) do s.lengthPlus = Some(if op == "+" then c + d else c - d)
          if op == "-" && !r.open && simple(r).exists(_ == pos + Lin(c + Q.One)) then s.mirror = true
      s
    private def checked(op: String, l: Sop, r: Sop): Sop =
      val divisor = r.neverZero || fixedOf(r).flatMap(numeric).exists(_ != Q.Zero)
      val texts = kind(l) == Kind.Text
      careful(l, r)(ks => op match
        case "==" | "!="           => true
        case "<" | "<=" | ">" | ">=" | "+" => ks.distinct.length == 1 && ks.head != Kind.Mixed
        case "/" | "%"             => ks.forall(_ == Kind.Number) && divisor
        case "^"                   => ks.forall(_ == Kind.Number) && fixedOf(r).flatMap(numeric).exists(q => q.isInt && q >= Q.Zero)
        case _                     => ks.forall(_ == Kind.Number), text = op == "+" && texts)(plainBinary(op, l, r))
    private def plainBinary(op: String, l: Sop, r: Sop): Sop =
      firstBad(l, r).getOrElse {
        val m = l.meta ++ r.meta
        val f = (xs: List[RV]) => arithmetic(op, xs(0), xs(1))
        def exact: Option[Sop] = for a <- asNumber(l); b <- asNumber(r); s <- op match
            case "+"                => add(a, b, m)
            case "-"                => add(a, Number(b.n * Q(-1), b.d, -b.zero, b.float), m)
            case "*"                => multiply(l, r, a, b, m)
            case "/"                => divide(a, b, m)
            case "%" if b.d.isConst && b.n.isConst => modulo(a, b.n.const, m)
            case "%" | "^"          => None
            case _                  => add(a, Number(b.n * Q(-1), b.d, -b.zero, b.float), m).flatMap(d => asNumber(d).map(against(_, op, Q.Zero, m)))
          yield s
        def regions: Option[Sop] = (l.body, r.body) match
          case (x: Number, y: Fin) if Comparisons(op) => region(x, domain(y).flatMap(numeric), l.meta).flatMap(z => tableOf(List(z, r), f))
          case (x: Fin, y: Number) if Comparisons(op) => region(y, domain(x).flatMap(numeric), r.meta).flatMap(z => tableOf(List(l, z), f))
          case _ => None
        val s = tableOf(List(l, r), f).orElse(exact).orElse(regions).getOrElse(pointwise(l, r)(f))
        if op == "==" then s.onlyAt = List((l, r), (r, l)).collectFirst(Function.unlift { (x, y) =>
          for a <- asNumber(x) if a.d == one && a.n.terms == pos.terms; c <- constOf(y); q <- numeric(c) yield q - a.n.const })
        s
      }

    private def connective(op: String, l: Sop, r: Sop): Sop = pointwise(truth(l), truth(r))(xs =>
      Bool(if op == "and" then truthy(xs(0)) && truthy(xs(1)) else truthy(xs(0)) || truthy(xs(1))))

    private def ifElse(c: Sop, y: Sop, n: Sop): Sop =
      careful(c, y, n)(ks => ks(1) == ks(2) && ks(1) != Kind.Mixed, text = kind(y) == Kind.Text)(plainIf(c, y, n))
    private def plainIf(c0: Sop, y: Sop, n: Sop): Sop =
      val c = truth(c0)
      firstBad(c, y, n).getOrElse {
        val f = (xs: List[RV]) => if truthy(xs(0)) then xs(1) else xs(2)
        val m = c.meta ++ y.meta ++ n.meta
        def exact = for a <- asNumber(y); b <- asNumber(n); if a.d == b.d && (a.d.isConst || a.zero == b.zero) yield
          val k = Q(lcm(scale(a.n), scale(b.n)))
          val bit = tabled(c.body.asInstanceOf[Fin], v => if truthy(v) then 1L else 0L)
          number(choose(bit, a.n * k, b.n * k) * (Q.One / k), a.d, a.zero, a.float || b.float, m)
        tableOf(List(c, y, n), f).orElse(exact).getOrElse(pointwise(c, y, n)(f))
      }

    private def roundOf(s: Sop): Sop = careful(s)(_.head == Kind.Number)(plainRound(s))
    private def plainRound(s: Sop): Sop = s.body match
      case _: Bad => s
      case x: Number if x.d.isConst && x.n.const.isInt && x.n.terms.values.forall(_.isInt) => Sop(Number(x.n, x.d, x.zero, false), s.meta)
      case _ => pointwise(s) { case List(v) => int(numeric(v).getOrElse(throw PyError("round of a text")).round); case _ => Err }

    private def indicator(s: Sop): Sop =
      val b = truth(s)
      val r = if b.body.isInstanceOf[Bad] then b else pointwise(b)(xs => int(if truthy(xs.head) then 1 else 0))
      r.onlyAt = b.onlyAt
      r

    private def in(s: Sop, xs: List[RV]): Sop = s.body match
      case x: Number =>
        region(x, xs.flatMap(numeric).toVector, s.meta).flatMap(z => tableOf(List(z), v => Bool(xs.exists(same(_, v.head)))))
          .getOrElse(bad("a list with too many numbers"))
      case _ => pointwise(s)(v => Bool(xs.exists(same(_, v.head))))

    // -- selectors -----------------------------------------------------------------------------------------------

    private def comparisons(t: Tree): List[Tree.Cmp] = t match
      case c: Tree.Cmp    => List(c)
      case Tree.And(l, r) => comparisons(l) ++ comparisons(r)
      case Tree.Or(l, r)  => comparisons(l) ++ comparisons(r)
      case Tree.Not(x)    => comparisons(x)

    /** Integer numbers that grow with the position: from j < i follows x(j) <= x(i), or x(j) < x(i) if strict,
      * whenever the s-ops `among` have equal values at j and i. */
    private final case class Growing(x: Lin, among: List[Sop], strict: Boolean)
    private var growing = List(Growing(pos, Nil, true))
    private def sameSop(a: Sop, b: Sop) = (a eq b) || (a.body eq b.body)

    /** The conjunctions of a selector; None if there are too many. */
    private def clauses(t: Tree): Option[List[List[Tree.Cmp]]] =
      def go(t: Tree, positive: Boolean): Option[List[List[Tree.Cmp]]] =
        def both(l: Tree, r: Tree) = for a <- go(l, positive); b <- go(r, positive); if a.length * b.length <= 256 yield
          for x <- a; y <- b yield x ++ y
        def either(l: Tree, r: Tree) = for a <- go(l, positive); b <- go(r, positive) yield a ++ b
        t match
          case c: Tree.Cmp    => Some(List(List(if positive then c else Tree.Cmp(c.key, c.query, Negation(c.op)))))
          case Tree.Not(x)    => go(x, !positive)
          case Tree.And(l, r) => if positive then both(l, r) else either(l, r)
          case Tree.Or(l, r)  => if positive then either(l, r) else both(l, r)
      go(t, true)

    private def equalAt(c: List[Tree.Cmp], among: List[Sop]) =
      among.forall(s => c.exists(x => x.op == "==" && sameSop(x.key, x.query) && sameSop(x.key, s)))
    private def simple(s: Sop): Option[Lin] = asNumber(s).filter(_.d.isConst).map(_.n)
    /** key = k * x + a, for a growing x. */
    private def growth(c: List[Tree.Cmp], key: Lin): List[(Growing, Q, Q)] =
      for g <- growing if equalAt(c, g.among); shape = Lin(key.terms, Q.Zero); k <- shape.ratio(Lin(g.x.terms, Q.Zero)).toList
      yield (g, k, key.const - k * g.x.const)

    /** Does the selector only select positions j <= i? */
    private def implied(t: Tree): Boolean = clauses(t).exists(_.forall { c =>
      c.exists { case Tree.Cmp(ks, qs, op0) =>
        (constOf(ks), constOf(qs)) match
          case (Some(a), Some(b)) => try !comparison(op0, a, b) catch case _: PyError => false
          case _ => (for key <- simple(ks); query <- simple(qs) yield
            growth(c, key).exists { (g, k, a) =>
              val op = if k < Q.Zero then Flip(op0) else op0
              // The query has the form k * x + b, or it is a constant and x is the position.
              def limit(b: Q): Option[Q] = op match // x(j) - x(i) <= limit, or x(j) <= limit
                case "==" | "<=" => Some(Q(((b - a) / k).floor))
                case "<"         => val d = (b - a) / k; Some(Q(if d.isInt then d.n - 1 else d.floor))
                case _           => None
              Lin(query.terms, Q.Zero).ratio(Lin(g.x.terms, Q.Zero)) match
                case Some(k2) if k2 == k => limit(query.const - k * g.x.const).exists(_ <= (if g.strict then Q.Zero else Q(-1)))
                case _ => query.isConst && g.x == pos && limit(query.const).exists(_ <= Q.Zero)
            }).getOrElse(false)
      }
    })

    /** Does the selector select at most one position? */
    private def unique(t: Tree): Boolean = clauses(t).exists { cs =>
      val live = cs.filterNot(_.exists(c => (fixedOf(c.key), fixedOf(c.query)) match
        case (Some(a), Some(b)) => try !comparison(c.op, a, b) catch case _: PyError => false
        case _ => false))
      live.length <= 1 && live.forall(c => c.exists(x => x.op == "==" && simple(x.key).exists(k => growth(c, k).exists(_._1.strict))))
    }

    /** The selector with its finite components. */
    private final class Compiled(val tree: Tree):
      private val keys = mutable.ArrayBuffer.empty[Sop]
      private val queries = mutable.ArrayBuffer.empty[Sop]
      private def component(xs: mutable.ArrayBuffer[Sop], s: Sop): Int = xs.indexWhere(sameSop(_, s)) match
        case -1 => xs += s; xs.length - 1
        case i  => i
      var problem = Option.empty[String]
      /** From this distance on, the comparisons of positions do not change. */
      var far = 0

      private def texts(s: Sop) = s.body match
        case f: Fin => (domain(f).exists(_.isInstanceOf[Str]), domain(f).exists(numeric(_).isDefined))
        case _      => (false, true)

      private def test(t: Tree): Test = t match
        case Tree.And(l, r) => Test.And(test(l), test(r))
        case Tree.Or(l, r)  => Test.Or(test(l), test(r))
        case Tree.Not(x)    => Test.Not(test(x))
        case Tree.Cmp(k, q, op) =>
          def values(k: Option[Sop], q: Option[Sop], f: (RV, RV) => Boolean): Test =
            (k ++ q).map(_.body).collectFirst { case Bad(r) => r } match
              case Some(r) => problem = problem.orElse(Some(r)); Const(false)
              case None    => Test.Values(k.fold(-1)(component(keys, _)), q.fold(-1)(component(queries, _)), f)
          val compared: (RV, RV) => Boolean = (a, b) => a != Err && b != Err && comparison(op, a, b)
          val ((kt, kn), (qt, qn)) = (texts(k), texts(q))
          if op != "==" && op != "!=" && (kt && qn || kn && qt) then
            problem = problem.orElse(Some("a selector orders texts and numbers"))
            return Const(false)
          (constOf(k), constOf(q)) match
            case (Some(a), Some(b)) => Const(compared(a, b))
            case (_, Some(b)) => (k.body, numeric(b)) match
              case (x: Number, Some(c)) => values(Some(against(x, op, c, k.meta)), None, (a, _) => truthy(a))
              case (_: Number, None)    => Const(op == "!=")
              case _                    => values(Some(k), None, (a, _) => compared(a, b))
            case (Some(a), _) => (q.body, numeric(a)) match
              case (x: Number, Some(c)) => values(None, Some(against(x, Flip(op), c, q.meta)), (_, b) => truthy(b))
              case (_: Number, None)    => Const(op == "!=")
              case _                    => values(None, Some(q), (_, b) => compared(a, b))
            case _ => (k.body, q.body) match
              case (x: Number, y: Number) if x.d.isConst && y.d.isConst && x.n.terms.keySet == pos.terms.keySet && x.n.terms == y.n.terms =>
                val (c, a) = (x.n.terms.head._2, x.n.const - y.n.const)
                val zero = RV.Num(Q.Zero, false)
                far = far max ((if a < Q.Zero then -a else a) / (if c < Q.Zero then -c else c)).floor.toInt + 1
                Distance(d => comparison(op, RV.Num(a - c * Q(d), false), zero))
              case (x: Number, y: Fin) => region(x, domain(y).flatMap(numeric), k.meta) match
                case Some(z) => values(Some(z), Some(q), compared)
                case None    => values(Some(toFinite(k)), Some(q), compared)
              case (x: Fin, y: Number) => region(y, domain(x).flatMap(numeric), q.meta) match
                case Some(z) => values(Some(k), Some(z), compared)
                case None    => values(Some(k), Some(toFinite(q)), compared)
              case _ => values(Some(toFinite(k)), Some(toFinite(q)), compared)

      private val whole = test(tree)

      /** The test when the comparisons of positions are known. */
      private def simplify(t: Test, distance: Long): Test = t match
        case Test.And(l, r) => (simplify(l, distance), simplify(r, distance)) match
          case (Const(true), x)                    => x
          case (x, Const(true))                    => x
          case (Const(false), _) | (_, Const(false)) => Const(false)
          case (x, y)                              => if (x eq l) && (y eq r) then t else Test.And(x, y)
        case Test.Or(l, r) => (simplify(l, distance), simplify(r, distance)) match
          case (Const(false), x)                   => x
          case (x, Const(false))                   => x
          case (Const(true), _) | (_, Const(true)) => Const(true)
          case (x, y)                              => if (x eq l) && (y eq r) then t else Test.Or(x, y)
        case Test.Not(x) => simplify(x, distance) match
          case Const(b) => Const(!b)
          case y        => if y eq x then t else Test.Not(y)
        case Distance(f) => Const(f(distance))
        case _           => t

      /** The tests at the distances 0, 1, ..., far - 1 and at all larger ones. */
      val near: Vector[Test] = (0 until far).map(simplify(whole, _)).toVector
      val rest: Test = simplify(whole, far)

      private def tuple(xs: mutable.ArrayBuffer[Sop]): Vec =
        val vs = xs.map(s => vec(s.body.asInstanceOf[Fin])).toList
        val size = xs.map(s => BigInt(domain(s.body.asInstanceOf[Fin]).length)).product
        if size > MaxTable then problem = problem.orElse(Some("a selector with too many combinations of values"))
        if vs.isEmpty then Vec.const(0L) else if vs.length == 1 then vs.head
        else Vec.MapV(vs, _.map(_.toString).mkString("\u0003"))
      lazy val key: Vec = tuple(keys)
      lazy val query: Vec = tuple(queries)

      private def parts(v: Value, n: Int): Array[RV] =
        if n == 0 then Array.empty else if n == 1 then Array(dec(v))
        else v.toString.split("\u0003", -1).map(x => dec(if x.head == '-' || x.head.isDigit then x.toLong else x))
      def pred(t: Test): Pred =
        def holds(t: Test, q: Array[RV], k: Array[RV]): Boolean = t match
          case Const(b)       => b
          case Test.And(l, r) => holds(l, q, k) && holds(r, q, k)
          case Test.Or(l, r)  => holds(l, q, k) || holds(r, q, k)
          case Test.Not(x)    => !holds(x, q, k)
          case Test.Values(i, j, f) => f(if i < 0 then Err else k(i), if j < 0 then Err else q(j))
          case Distance(_)    => throw IllegalStateException("an open distance")
        val (nk, nq) = (keys.length, queries.length)
        t match
          case Const(b) => (_, _) => b
          case _        => (q, k) => holds(t, parts(q, nq), parts(k, nk))

      /** Does every position i select i itself, or position 0? */
      val nonempty: Boolean =
        def itself(t: Tree): Option[Boolean] = t match
          case Tree.And(l, r) => (itself(l), itself(r)) match
            case (Some(false), _) | (_, Some(false)) => Some(false)
            case (Some(true), Some(true))            => Some(true)
            case _                                   => None
          case Tree.Or(l, r) => itself(Tree.Not(Tree.And(Tree.Not(l), Tree.Not(r))))
          case Tree.Not(x)   => itself(x).map(!_)
          case Tree.Cmp(k, q, op) =>
            val fixed = for x <- constOf(k); y <- constOf(q); r <- (try Some(comparison(op, x, y)) catch case _: PyError => None) yield r
            if fixed.isDefined then fixed
            else if sameSop(k, q) then Some(Set("==", "<=", ">=")(op))
            else (for a <- simple(k); b <- simple(q) if a.terms == b.terms yield comparison(op, RV.Num(a.const, false), RV.Num(b.const, false)))
        itself(tree).contains(true) || selectsStart
      /** Does every position i select position length - 1 - i and no other? */
      val mirrored: Boolean = tree match
        case Tree.Cmp(k, q, "==") => (q.mirror && !k.open && simple(k).contains(pos)) || (k.mirror && !q.open && simple(q).contains(pos))
        case _                    => false
      /** Does every position select position 0? */
      lazy val selectsStart: Boolean =
        def go(t: Tree): Option[Boolean] = t match
          case Tree.And(l, r) => (go(l), go(r)) match
            case (Some(false), _) | (_, Some(false)) => Some(false)
            case (Some(true), Some(true))            => Some(true)
            case _                                   => None
          case Tree.Or(l, r) => (go(l), go(r)) match
            case (Some(true), _) | (_, Some(true)) => Some(true)
            case (Some(false), Some(false))        => Some(false)
            case _                                 => None
          case Tree.Not(x) => go(x).map(!_)
          case Tree.Cmp(k, q, op) =>
            val a = constOf(k).orElse(simple(k).filter(_.terms.keySet == pos.terms.keySet).map(l => RV.Num(l.const, false)))
            for x <- a; y <- fixedOf(q); r <- (try Some(comparison(op, x, y)) catch case _: PyError => None) yield r
        go(tree).contains(true)

    private val compiled = java.util.IdentityHashMap[Tree, Compiled]()

    private val nothing: Value = "none"
    private def shifted(v: Vec, by: Int): Vec = if by == 0 then v else Vec.Shift(v, by, nothing)
    /** 1 if there is a position i - t. */
    private def reaches(t: Int): Lin = if t == 0 then one else
      asNumber(bit(Lin(Q(t)) - pos, false, Constant)).get.n

    /** The sum of the values at the selected positions, or their number. */
    private def total(c: Compiled, value: Option[Sop]): Either[String, Lin] =
      val weights = value.map(v => asNumber(v).filter(_.d.isConst).orElse(asNumber(toFinite(v))))
      if weights.exists(_.isEmpty) then return Left(value.map(toFinite).map(_.body) match
        case Some(Bad(r)) => r
        case _            => "a sum of texts")
      val w = weights.flatten.map(_.n)
      val k = w.fold(Q.One)(x => Q(scale(x)))
      val unit = w.fold(one)(_ * k)
      val (lo, hi) = bounds(unit)
      if w.isDefined && (lo.isEmpty || hi.isEmpty) then return Left(unbounded(value.get.show + ", which is averaged,"))
      val v = linear(unit)
      val limit = maxLength.map(n => BigInt(n))
      val base = c.rest match
        case Const(false) => Lin(Q.Zero)
        case Const(true) if unit.isConst => (pos + one) * unit.const
        case t =>
          val (key, query, pred) = if t == Const(true) then (Vec.const(0L), Vec.const(0L), c.pred(t)) else (c.key, c.query, c.pred(t))
          val s = atom(Vec.Sum(key, query, v, pred), if lo.get.n >= 0 then Some(0) else limit.map(_ * lo.get.n),
            if hi.get.n <= 0 then Some(0) else limit.map(_ * hi.get.n))
          if lo.get.n >= 0 then nonzero(s.terms.head._1) = () =>
            val marked: Option[Vec] = if unit.isConst then Some(Vec.MapV(List(key), xs => s"1|${xs.head.toString}|${xs.head.isInstanceOf[Long]}"))
              else v match
                case m: Vec.MapV => Some(Vec.MapV(List(m, key), xs => s"${if xs(0) == 0L then 0 else 1}|${xs(1).toString}|${xs(1).isInstanceOf[Long]}"))
                case _           => None
            marked.map(k => Vec.Attend(Pick.First, k, query, Vec.const(1L), (q, x) =>
              val s = x.toString
              val (from, to) = (2, s.lastIndexOf('|'))
              s.head == '1' && { val y = s.substring(from, to); pred(q, if s.substring(to + 1) == "true" then y.toLong else y) }, false, Some(0L)))
          s
      // The nearest positions, where comparisons of positions may decide otherwise.
      val finite = if c.near.forall(_ == c.rest) then None else value.map(toFinite)
      finite.map(_.body) match
        case Some(Bad(r)) => return Left(r)
        case _ =>
      val fixes = c.near.zipWithIndex.filter((t, _) => t != c.rest).map { (t, d) => (t, c.rest) match
        case (Const(a), Const(b)) if unit.isConst => reaches(d) * (if a == b then Q.Zero else if a then unit.const else -unit.const)
        case _ =>
          val (p, q) = (c.pred(t), c.pred(c.rest))
          val vs = finite.map(s => tabled(s.body.asInstanceOf[Fin], x => long(numeric(x).getOrElse(Q.Zero) * k))).getOrElse(Vec.const(1L))
          val m = Vec.MapV(List(c.query, shifted(c.key, d), shifted(vs, d)), xs =>
            if xs(1) == nothing || xs(2) == nothing then 0L
            else (if p(xs(0), xs(1)) then Values.num(xs(2)) else 0L) - (if q(xs(0), xs(1)) then Values.num(xs(2)) else 0L))
          val top = (lo.get.n.abs max hi.get.n.abs)
          atom(m, Some(-top), Some(top)) }
      Right(fixes.foldLeft(base)(_ + _) * (Q.One / k))

    private def width(c: Compiled): Lin =
      val w = total(c, None).toOption.get
      if c.nonempty then positive += w
      // A count of earlier positions like this one grows with the position.
      for cs <- clauses(c.tree); if cs.length == 1; if w.terms.nonEmpty && !growing.exists(_.x == w) do
        val (equal, others) = cs.head.partition(x => x.op == "==" && sameSop(x.key, x.query))
        val (before, conditions) = others.partition(x => (for a <- simple(x.key); b <- simple(x.query) if a.terms == b.terms && a.terms == pos.terms yield
          val d = b.const - a.const // j <= i + d, j < i + d
          x.op == "<=" && d >= Q.Zero || x.op == "<" && d >= Q.Zero).contains(true))
        // j <= i or j < i counts every earlier position; a condition on the key alone may leave some out.
        if conditions.forall(x => constOf(x.query).isDefined) && before.nonEmpty then
          growing ::= Growing(w, equal.map(_.key), conditions.isEmpty)
      w

    /** The value at the only selected position, or at one of them. */
    private def pick(c: Compiled, v: Fin, default: Option[RV], m: Meta): Sop =
      val none = default.map(enc).getOrElse(nothing)
      val value = vec(v)
      def attend(by: Int, strict: Boolean) =
        val p = c.pred(c.rest)
        Vec.Attend(Pick.Last, shifted(c.key, by), c.query, shifted(value, by), (q, k) => k != nothing && p(q, k), strict, Some(none))
      val differ = c.near.zipWithIndex.filter((t, _) => t != c.rest)
      val r: Vec =
        if differ.isEmpty then attend(0, false)
        else if c.rest != Const(false) && differ.map(_._2) == Vector(0) && differ.head._1 == Const(false) then attend(0, true)
        else
          val last = if c.rest == Const(false) then Vec.const(none) else attend(c.near.length, false)
          c.near.zipWithIndex.reverse.filter(_._1 != Const(false)).foldLeft(last) { case (acc, (t, d)) =>
            val p = c.pred(t)
            if d == 0 && t == Const(true) then value
            else Vec.MapV(List(acc, c.query, shifted(c.key, d), shifted(value, d)), xs =>
              if xs(3) != nothing && xs(2) != nothing && p(xs(1), xs(2)) then xs(3) else xs(0)) }
      fromRoot(Root(r, (domain(v) ++ default).map(enc).distinct), m)

    private def selected(t: Tree, value: Option[Sop]): Either[Sop, (Compiled, Meta)] =
      val cs = comparisons(t)
      def problem: Option[Sop] =
        // Keys and values are read at other positions than the result.
        firstBad((cs.flatMap(c => List(c.key, c.query)) ++ value)*).orElse(
          (cs.map(_.key) ++ value).find(_.meta.late.isDefined).map(s =>
            bad(s"${s.show} is read at positions before the last one, but it ${s.meta.late.get}")))
      problem.toLeft(()).flatMap { _ =>
        val c = compiled.computeIfAbsent(t, _ => Compiled(t))
        c.key; c.query
        c.problem.map(bad(_)).toLeft {
          val sops = cs.flatMap(c => List(c.key, c.query)) ++ value
          val late = cs.flatMap(_.query.meta.late).headOption.orElse(if implied(t) then None else Some(
            s"may look at later positions (${selectorNames.getOrDefault(t, "a selector")} is not known to select only positions up to its own)"))
          (c, Meta(late, cs.forall(_.query.meta.uniform), sops.flatMap(_.meta.errors).distinct.toVector,
            sops.flatMap(_.meta.errorsAtEnd).distinct.toVector))
        }
      }
    private val selectorNames = java.util.IdentityHashMap[Tree, String]()

    private def aggregate(t: Tree, value: Sop, default: RV): Sop = selected(t, Some(value)) match
      case Left(b) => b
      case Right((c, m)) if m.late.isDefined && !m.uniform =>
        // The value is causal, so its table shows its values at every position.
        val text = kind(value)
        val same = text != Kind.Mixed && (text == kind(constant(default)) || c.selectsStart || c.mirrored)
        val averaged = !unique(t) && (text != Kind.Number || (value.body match
          case f: Fin => domain(f).exists(_.isInstanceOf[Bool])
          case _      => false))
        if !same then bad(s"an s-op that may mix texts and numbers and ${m.late.get}", m)
        else if averaged then bad(s"the average of several texts or Booleans may be an error at a position before the last one, and the s-op ${m.late.get}", m)
        else
          val r = combine(t, value, default, c, m)
          if r.open then r.isText = text == Kind.Text
          r.neverZero = value.onlyAt.contains(Q.Zero) && c.selectsStart
          r
      case Right((c, m)) => combine(t, value, default, c, m)
    private def combine(t: Tree, value: Sop, default: RV, c: Compiled, m: Meta): Sop =
        val absent = if c.nonempty || c.mirrored then None else Some(default)
        def single(v: Sop, m: Meta): Sop = toFinite(v) match
          case s if s.body.isInstanceOf[Bad] => s
          case s => pick(c, s.body.asInstanceOf[Fin], absent, m)
        val kinds = value.body match
          case f: Fin => domain(f).filter(_ != Err).map { case Str(_) => 's'; case Bool(_) => 'b'; case _ => 'n' }.distinct
          case _      => Vector('n')
        if unique(t) then single(value, m)
        else if kinds == Vector('n') then
          constOf(value) match
            case Some(RV.Num(q, _)) => single(constant(RV.Num(q, true)), m)
            case _ =>
              val w = width(c)
              // An s-op that is 1 at position 0 only, which every position selects.
              val n = if value.onlyAt.contains(Q.Zero) && c.selectsStart then Right(one) else total(c, Some(value))
              if w.isConst && w.const == Q.Zero then constant(default, m) // selects nothing
              else (n, if absent.isEmpty then Some(Q.Zero) else numeric(default)) match
                case (Left(r), _)  => bad(r)
                case (_, None)     => bad("a text as the default of an average")
                case (Right(n), Some(z)) => number(n, w, z, true, m)
        else if kinds.length > 1 then bad(s"${value.show} mixes kinds of values and may be averaged")
        else
          // The original refuses to average texts and Booleans.
          val s = single(value, m)
          if s.body.isInstanceOf[Bad] then s
          else against(Number(width(c), one, Q.Zero, false), ">=", Q(2), Constant) match
            case b if constOf(b).contains(Bool(false)) => s
            case b => failing(s, tabled(b.body.asInstanceOf[Fin], v => if truthy(v) then 1L else 0L), "the average of several texts or Booleans")

    // -- the library ----------------------------------------------------------------------------------------------

    private val indices = named("indices", Sop(Number(pos, one, Q.Zero, false), Meta(None, false, Vector.empty, Vector.empty)))
    private val letters = symbols.map((s, _) => enc(Str(s))).toVector
    private val tokens = named("tokens_str", fromRoot(Root(Vec.Token(), letters), Meta(None, false, Vector.empty, Vector.empty)))
    private def named(n: String, s: Sop) = { s.name = n; s }
    private val always = Tree.Cmp(constant(int(1)), constant(int(1)), "==")
    private val length = named("length", Sop(Number(pos + one, one, Q.Zero, false), Meta(Some("depends on the length of the input"), true,
      Vector.empty, Vector.empty)))
    private val zero = constant(int(0))
    private val yes = constant(int(1))
    length.lengthPlus = Some(Q.Zero)

    private def selectorWidth(t: Tree): Sop = selected(t, None) match
      case Left(b)       => b
      case Right((c, m)) => number(width(c), one, Q.Zero, false, m)
    private def hasFocus(t: Tree) = binary(">", aggregate(t, yes, int(0)), zero)
    private def anywhere(s: Sop) = binary(">", aggregate(always, indicator(s), int(0)), zero)

    private def library: Map[String, V] =
      def sop(v: V): Sop = lift(v)
      def tree(v: V): Tree = selector(v)
      def cmp(k: Sop, q: Sop, op: String) = Tree.Cmp(k, q, op)
      def marked(s: V, v: V, op: String): Sop =
        val (x, y) = (sop(s), sop(v))
        val other = Tree.And(cmp(x, y, "=="), cmp(indices, indices, op))
        connective("and", binary("==", x, y), negate2(hasFocus(other)))
      def fun(n: String, k: Int)(f: List[V] => V) = n -> (Fun(n, k, f): V)
      def identical(s: Sop) = cmp(s, s, "==")
      Map(
        "full_s" -> Selector(always, "full_s"), "length" -> S(length),
        fun("selector_width", 1)(a => S(selectorWidth(tree(a(0))))),
        fun("has_focus", 1)(a => S(hasFocus(tree(a(0))))),
        fun("count", 2)(a => S(roundOf(binary("*", length, aggregate(always, indicator(sop(equal(a(0), a(1)))), int(0)))))),
        fun("contains", 2)(a => S(anywhere(sop(equal(a(0), a(1)))))),
        fun("max", 2)(a => either(compare(">", a(0), a(1)), a(0), a(1))),
        fun("min", 2)(a => either(compare("<", a(0), a(1)), a(0), a(1))),
        fun("average", 1)(a => S(aggregate(always, sop(a(0)), int(0)))),
        fun("load_from_location", 2)(a => S(aggregate(cmp(indices, sop(a(1)), "=="), sop(a(0)), int(0)))),
        fun("shift", 3)(a => S(aggregate(cmp(sop(operate("+", S(indices), a(1))), indices, "=="), sop(a(0)), plain(a(2))))),
        fun("mark_last_instance", 2)(a => S(marked(a(0), a(1), ">"))),
        fun("mark_first_instance", 2)(a => S(marked(a(0), a(1), "<"))),
        fun("select_from_last", 2)(a => Selector(cmp(marked(a(0), a(1), ">"), constant(Bool(true)), "=="), "")),
        fun("select_from_first", 2)(a => Selector(cmp(marked(a(0), a(1), "<"), constant(Bool(true)), "=="), "")),
        fun("sort", 2) { a =>
          val key = sop(a(1))
          val earlier = Tree.Or(cmp(key, key, "<"), Tree.And(identical(key), cmp(indices, indices, "<")))
          S(aggregate(cmp(named("target_position", selectorWidth(earlier)), indices, "=="), sop(a(0)), int(0)))
        },
        fun("select_next_identical", 1) { a =>
          val s = sop(a(0))
          val n = selectorWidth(Tree.And(identical(s), cmp(indices, indices, "<")))
          Selector(Tree.And(identical(s), cmp(n, binary("+", n, yes), "==")), "")
        })
    private def negate2(s: Sop) = if s.body.isInstanceOf[Bad] then s else negate(truth(s))

    // -- expressions -----------------------------------------------------------------------------------------------

    private def fail(m: String) = throw VariantError(m)
    private def lift(v: V): Sop = v match
      case S(s)           => s
      case Atom(a)        => constant(a)
      case Unsupported(r) => bad(r)
      case Selector(_, _) => fail("a selector is used where an s-op is expected")
      case _              => fail("a list, dict or function is used where an s-op is expected")
    private def selector(v: V): Tree = v match
      case Selector(t, _) => t
      case _              => fail("expected a selector")
    private def plain(v: V): RV = v match
      case Atom(a) => a
      case _       => fail("expected a number, a text, True or False")
    private def python[A](f: => A): A = try f catch case e: PyError => fail(e.getMessage)
    private def isSop(v: V) = v.isInstanceOf[S] || v.isInstanceOf[Unsupported]

    private def equal(a: V, b: V) = compare("==", a, b)
    private def compare(op: String, a: V, b: V): V = operate(op, a, b)
    private def either(c: V, y: => V, n: => V): V = c match
      case Selector(_, _) => fail("a selector as a condition")
      case _ if isSop(c)  => S(ifElse(lift(c), lift(y), lift(n)))
      case _              => if holds(c) then y else n
    private def holds(v: V): Boolean = v match
      case Atom(a)   => truthy(a)
      case ListV(xs) => xs.nonEmpty
      case DictV(xs) => xs.nonEmpty
      case _         => fail("expected a value")

    private def operate(op: String, a: V, b: V): V = (op, a, b) match
      case ("and" | "or", Selector(x, _), Selector(y, _)) => Selector(if op == "and" then Tree.And(x, y) else Tree.Or(x, y), "")
      case (_, _: Selector, _) | (_, _, _: Selector)      => fail(s"cannot apply '$op' to a selector and another value")
      case ("and" | "or", _, _) if isSop(a) || isSop(b)   => S(connective(op, lift(a), lift(b)))
      case ("and", _, _)                                  => if holds(a) then b else a
      case ("or", _, _)                                   => if holds(a) then a else b
      case ("+", ListV(xs), ListV(ys))                    => ListV(xs ++ ys)
      case _ if isSop(a) || isSop(b)                      => S(binary(op, lift(a), lift(b)))
      case (_, Atom(x), Atom(y))                          => Atom(python(arithmetic(op, x, y)))
      case _                                              => fail(s"cannot apply '$op' to these values")

    private def items(v: V): List[V] = v match
      case ListV(xs) => xs
      case DictV(xs) => xs.values.map(x => Atom(x._1)).toList
      case _         => fail("expected a list or a dict to loop over")
    private def key(v: RV): RV = numeric(v).fold(v)(q => RV.Num(q, false))
    private def bind(env: Env, names: List[String], v: V): Unit =
      if names.length == 1 then env.set(names.head, v)
      else
        val parts = v match
          case Atom(Str(s)) => s.map(c => Atom(Str(c.toString))).toList
          case _            => items(v)
        if parts.length != names.length then fail(s"${names.length} names for ${parts.length} values")
        names.zip(parts).foreach(env.set)

    private def index(x: V, i: V): V = (x, i) match
      case (DictV(d), Atom(a))  => d.getOrElse(key(a), fail(s"index [$a] not in dict"))._2
      case (DictV(_) | ListV(_) | Atom(Str(_)), S(s)) if s.open => S(careful(s)(_ => false)(s))
      case (DictV(d), _: S)     =>
        val s = lift(i)
        val values = d.map((k, v) => k -> plain(v._2))
        def look(xs: List[RV]) = values.getOrElse(key(xs.head), throw PyError("a key that is not in the dict"))
        S(s.body match
          case n: Number => region(n, values.keys.flatMap(numeric).toVector, s.meta).flatMap(z => tableOf(List(z), look)).getOrElse(bad("a large dict"))
          case _         => pointwise(s)(look))
      case (ListV(_) | Atom(Str(_)), _) =>
        val xs = x match
          case ListV(ys) => ys
          case _         => plain(x).asInstanceOf[Str].s.map(c => Atom(Str(c.toString))).toList
        def at(v: RV): V = v match
          case RV.Num(q, false) if q.isInt && q < Q(xs.length) && q >= Q(-xs.length) => xs((if q < Q.Zero then q + Q(xs.length) else q).n.toInt)
          case RV.Num(_, true)  => throw VariantError("a list index that may be a float")
          case Bool(b)          => at(int(if b then 1 else 0))
          case _                => throw PyError("a list index out of range")
        i match
          case Atom(a) => python(at(a))
          case _: S    =>
            val s = lift(i)
            S(s.body match
              case n: Number =>
                if n.float then bad("a list index that may be a float")
                else region(n, (-xs.length until xs.length).map(k => Q(k)).toVector, s.meta).flatMap(z => tableOf(List(z), v => plain(at(v.head))))
                  .getOrElse(bad("a long list"))
              case f: Fin if domain(f).exists { case RV.Num(_, x) => x; case _ => false } => bad("a list index that may be a float")
              case _ => pointwise(s)(v => plain(at(v.head))))
          case _       => fail("a list index must be an integer or an s-op")
      case (S(s), Atom(a)) => numeric(a) match
        case Some(q) if q.isInt =>
          val where = if q >= Q.Zero then constant(a) else binary("+", length, constant(a))
          S(aggregate(Tree.Cmp(indices, where, "=="), s, int(0)))
        case _ => fail("an index into an s-op must be an integer")
      case (Unsupported(_), _) => x
      case _ => fail("only lists, dicts, texts and s-ops have an index")

    private var depth = 0
    private def eval(e: Expr, env: Env): V =
      def all(xs: List[Expr]) = xs.map(eval(_, env))
      def loop[A](names: List[String], over: Expr)(f: Env => A): List[A] = items(eval(over, env)).map { v =>
        val inner = Env(Some(env))
        bind(inner, names, v)
        f(inner) }
      e match
        case Expr.Str(s)    => Atom(Str(s))
        case Expr.Num(t)    => t.split('.') match
          case Array(a, b) => Atom(RV.Num(Q(BigInt(a + b), BigInt(10).pow(b.length)), true))
          case _           => Atom(int(BigInt(t)))
        case Expr.Var(n)    => env.get(n).getOrElse(fail(s"undefined variable '$n'"))
        case Expr.Index(x, i) => index(eval(x, env), eval(i, env))
        case Expr.Call(f, args) => eval(f, env) match
          case Fun(n, k, call) =>
            val xs = all(args)
            if xs.length != k then fail(s"$n needs $k arguments, got ${xs.length}")
            depth += 1
            if depth > 200 then fail(s"$n calls itself too often")
            val r = call(xs)
            depth -= 1
            r match
              case S(s) if s.name.isEmpty => s.name = s"$n(...)"
              case _ =>
            r
          case S(_) | Selector(_, _) => Unsupported("an s-op applied to an example input")
          case u: Unsupported        => u
          case _                     => fail("only functions can be called")
        case Expr.Unary(op, x) => (op, eval(x, env)) match
          case ("not", Selector(t, _))  => Selector(Tree.Not(t), "")
          case (_, _: Selector)         => fail(s"cannot apply '$op' to a selector")
          case ("len", ListV(xs))       => Atom(int(xs.length))
          case ("len", _)               => fail("len of something that is not a list")
          case ("indicator", v) if isSop(v) => S(indicator(lift(v)))
          case ("indicator", _)         => fail("indicator needs an s-op")
          case ("not", v)               => if isSop(v) then S(negate2(lift(v))) else Atom(Bool(!holds(v)))
          case ("round", v)             => if isSop(v) then S(roundOf(lift(v)))
            else Atom(int(numeric(plain(v)).getOrElse(fail("round of a text")).round))
          case ("-", v)                 => operate("*", v match { case Atom(Str(_)) => fail("- on a text"); case _ => v }, Atom(int(-1))) match
            case S(_) if texts(v)       => S(pointwise(lift(v))(xs => arithmetic("-", int(0), xs.head)))
            case r                      => r
          case (_, v)                   => if texts(v) then S(pointwise(lift(v))(xs => arithmetic("+", int(0), xs.head)))
            else operate("+", v, Atom(int(0)))
        case Expr.Binary("in", l, r) => (eval(l, env), eval(r, env)) match
          case (S(s), ListV(xs))         => S(in(s, xs.map(plain)))
          case (Atom(a), ListV(xs))      => Atom(Bool(xs.exists { case Atom(b) => same(a, b); case _ => false }))
          case (a: Atom, S(s))           => S(anywhere(lift(equal(S(s), a))))
          case (u: Unsupported, _)       => u
          case (_, u: Unsupported)       => u
          case _                         => fail("'in' needs an s-op or a value on the left, and a list or an s-op on the right")
        case Expr.Binary(op, l, r)  => operate(op, eval(l, env), eval(r, env))
        case Expr.If(y, c, n)       =>
          val cond = eval(c, env)
          either(cond, eval(y, env), eval(n, env))
        case Expr.Select(k, q, op)  => Selector(Tree.Cmp(lift(eval(k, env)), lift(eval(q, env)), op), "")
        case Expr.Aggregate(s, v, d) =>
          val (sel, value) = (eval(s, env), eval(v, env))
          val default = d.fold(int(0))(x => plain(eval(x, env)))
          sel match
            case u: Unsupported => u
            case _              => S(aggregate(selector(sel), lift(value), default))
        case Expr.ListOf(xs)        => ListV(all(xs))
        case Expr.DictOf(xs)        => dict(xs.map((k, v) => (eval(k, env), eval(v, env))))
        case Expr.ListComp(v, names, over) => ListV(loop(names, over)(eval(v, _)))
        case Expr.DictComp(k, v, names, over) => dict(loop(names, over)(e => (eval(k, e), eval(v, e))))
        case Expr.Range(xs)         =>
          all(xs).map { case Atom(RV.Num(q, false)) => q.n; case Atom(Bool(b)) => BigInt(if b then 1 else 0); case _ => fail("range needs integers") } match
            case List(n)       => ListV((BigInt(0) until n).map(x => Atom(int(x))).toList)
            case List(a, b)    => ListV((a until b).map(x => Atom(int(x))).toList)
            case List(a, b, c) if c != 0 => ListV((a until b by c).map(x => Atom(int(x))).toList)
            case _             => fail("range needs 1, 2 or 3 integers")
        case Expr.Zip(xs)           =>
          val ls = all(xs).map { case ListV(l) => l; case _ => fail("zip needs lists") }
          if ls.exists(_.length != ls.head.length) then fail("zip of lists of different lengths")
          ListV(ls.transpose.map(ListV(_)))
    private def texts(v: V) = v match
      case S(s) => s.body match { case f: Fin => domain(f).exists(_.isInstanceOf[Str]); case _ => false }
      case _    => false
    private def dict(xs: List[(V, V)]): V = DictV(xs.foldLeft(ListMap.empty[RV, (RV, V)]) { case (m, (k, v)) =>
      val a = plain(k)
      m.updated(key(a), (m.get(key(a)).fold(a)(_._1), v)) })

    // -- statements ----------------------------------------------------------------------------------------------------

    private val base: Env =
      val e = Env(None)
      def input(n: String, f: String => RV) = named(n, pointwise(tokens) { case List(Str(s)) => f(s); case _ => Err })
      def parsed(kind: String, exact: String)(s: String): RV =
        if s.matches(exact) then
          val (a, b) = s.dropWhile(c => c == '+' || c == '-').split('.') match
            case Array(a, b) => (a, b)
            case xs          => (xs(0), "")
          RV.Num(Q(BigInt(a + b) * (if s.startsWith("-") then -1 else 1), BigInt(10).pow(b.length)), kind == "float")
        else if s.exists(_.isDigit) || s.matches("(?i)[+-]?(inf|infinity|nan)") then throw VariantError(s"tokens_$kind of the symbol '$s'")
        else throw PyError(s"$kind of the symbol '$s'")
      e.vars ++= library
      e.vars ++= List("True" -> Atom(Bool(true)), "False" -> Atom(Bool(false)), "indices" -> S(indices), "tokens_str" -> S(tokens),
        "tokens_asis" -> S(tokens), "tokens" -> S(tokens), "tokens_bool" -> S(input("tokens_bool", _ => Bool(true))))
      // Symbols such as 1e5 are refused only where they are used.
      for (n, exact) <- List("int" -> "[+-]?[0-9]+", "float" -> "[+-]?[0-9]+(\\.[0-9]*)?") do
        e.vars(s"tokens_$n") = S(try input(s"tokens_$n", parsed(n, exact)) catch case x: VariantError => bad(x.getMessage))
      e
    private val topReserved = base.vars.keySet.toSet - "tokens"

    /** The last s-op that the file itself assigns. */
    private var last = Option.empty[String]

    private def run(s: Stmt, env: Env, assigned: List[(String, V)] => Unit, folder: Path): Unit =
      def at[A](line: Int)(f: => A): A = try f catch
        case e: VariantError if !e.getMessage.startsWith("line ") => throw VariantError(s"line $line: ${e.getMessage}")
        case _: StackOverflowError => throw VariantError(s"line $line: too deeply nested")
      s match
        case Stmt.Eval(line, e) => at(line)(eval(e, env))
        case Stmt.Assign(line, names, values) => at(line) {
          val vs = values.map(eval(_, env))
          val v = if vs.length == 1 then vs.head else ListV(vs)
          bind(env, names, v)
          val xs = names.map(n => n -> env.vars(n))
          xs.foreach {
            case (n, S(s))           => if s.name.isEmpty || s.name.endsWith("(...)") then s.name = n
            case (n, Selector(t, _)) => selectorNames.putIfAbsent(t, s"the selector '$n'")
            case _                   => }
          assigned(xs)
        }
        case Stmt.Def(line, name, params, body, result) => at(line) {
          val f: V = Fun(name, params.length, args =>
            val inner = Env(Some(env))
            params.zip(args).foreach(inner.set)
            body.foreach(run(_, inner, _ => (), folder))
            val rs = result.map(eval(_, inner))
            if rs.length == 1 then rs.head else ListV(rs))
          env.set(name, f)
          assigned(List(name -> f))
        }
        case Stmt.For(line, names, over, body) => at(line) {
          for v <- items(eval(over, env)) do
            bind(env, names, v)
            body.foreach(run(_, env, assigned, folder))
        }
        case Stmt.Load(line, file) => at(line) {
          val path = folder.resolve(file + ".rasp")
          if !Files.isRegularFile(path) then fail(s"no file $path")
          depth += 1
          if depth > 50 then fail("files that load each other")
          // Names that start with _ stay private to the file.
          val inner = Env(Some(base), topReserved)
          RaspSyntax.parse(Files.readString(path)).foreach(run(_, inner,
            xs => { val public = xs.filterNot(_._1.startsWith("_")); public.foreach(env.set); assigned(public) }, path.toAbsolutePath.getParent))
          depth -= 1
        }

    /** The s-op of this name, or the last one that the file assigns. */
    private def output(source: String, output: Option[String]): (String, Sop) =
      val env = Env(Some(base), topReserved)
      RaspSyntax.parse(source).foreach {
        case s: Stmt.Load => run(s, env, _ => (), dir)
        case s            => run(s, env, _.foreach { case (n, _: S) => last = Some(n); case _ => }, dir)
      }
      val name = output.orElse(last).getOrElse(fail("the program assigns no s-op; pass --output NAME"))
      env.get(name) match
        case Some(S(s)) => (name, s)
        case Some(_)    => fail(s"'$name' is not an s-op")
        case None       => fail(s"the program has no s-op '$name'")

    /** Does the original stop with an error on the word up to here? None if it never does. */
    private def failure(m: Meta): Option[Vec] =
      def seen(e: Vec): Vec = Vec.Attend(Pick.First, e, Vec.const(0L), Vec.const(1L), (_, k) => k != 0L, false, Some(0L))
      (m.errors.map(seen) ++ m.errorsAtEnd).reduceOption((a, b) =>
        Vec.MapV(List(a, b), xs => if xs.exists(_ != 0L) then 1L else 0L))

    /** The output at every position, as RaspRun shows it. The s-op must not depend on later positions. An error stops the
      * original, so that from its position on every output is ERROR. */
    def sequence(source: String, name: Option[String]): CoreSequence =
      val (n, s) = output(source, name)
      s.meta.late.foreach(r => fail(s"'$n' $r, so its outputs on a word are not known from the letters up to them"))
      // An integer stays a number, and everything else is a text.
      def shown(v: RV): Value = numeric(v) match
        case Some(q) if q.isInt && q.n.isValidLong => q.n.toLong
        case _                                     => RaspRun.show(v)
      val failed = failure(s.meta)
      val out = s.body match
        case Bad(r) => fail(s"'$n' is not supported: $r")
        case f: Fin => tabled(f, shown)
        case x: Number =>
          if x.d == one && x.n.const.isInt && x.n.terms.values.forall(_.isInt) && failed.isEmpty then linear(x.n)
          else toFinite(s).body match
            case f: Fin => tabled(f, shown)
            case _      => fail(s"'$n' has unboundedly many values that are not all integers" +
              (if failed.isDefined then ", or may stop with an error" else ""))
      val all = failed.fold(out)(e => Vec.MapV(List(out, e), xs => if xs(1) == 0L then xs(0) else "ERROR"))
      CoreSequence(Program(symbols.map((s, l) => enc(Str(s)) -> l), None, maxLength, all), Outputs.OfValue(all))

    def read(source: String, chosen: Option[String], label: Option[String]): Program =
      val (name, s) = output(source, chosen)
      val accepts: Sop = label match
        case Some(l) =>
          val n = l match
            case "True"  => Some(Q.One)
            case "False" => Some(Q.Zero)
            case _       => "-?[0-9]+".r.findFirstIn(l).filter(_ == l).map(x => Q(BigInt(x)))
          in(s, Str(l) :: n.map(q => RV.Num(q, false)).toList)
        case None =>
          s.body match
            case f: Fin if domain(f).exists(_.isInstanceOf[Str]) =>
              fail(s"'$name' has texts as values (${domain(f).collect { case Str(x) => x }.sorted.take(9).mkString(", ")}); pass --label TEXT to say which one accepts")
            case _ => truth(s)
      accepts.body match
        case Bad(r) => fail(s"'$name' is not supported: $r")
        case f: Fin =>
          val fails = failure(accepts.meta)
          val good = tabled(f, v => if truthy(v) then 1L else 0L)
          val accept = fails.fold(good)(e => Vec.MapV(List(good, e), xs => if xs(0) == 1L && xs(1) == 0L then 1L else 0L))
          Program(symbols.map((s, l) => enc(Str(s)) -> l), None, maxLength, accept)
        case _ => throw IllegalStateException("not a truth value")
