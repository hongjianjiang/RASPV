package raspv.drasp

/** Exact rational numbers in lowest terms with a positive denominator. */
final class Rat private (val num: BigInt, val den: BigInt) extends Ordered[Rat]:
  def isZero: Boolean = num.signum == 0
  def isInteger: Boolean = den == Rat.BigOne
  def signum: Int = num.signum

  def +(o: Rat): Rat =
    if isInteger && o.isInteger then Rat.int(num + o.num)
    else if den == o.den then Rat(num + o.num, den)
    else Rat(num * o.den + o.num * den, den * o.den)
  def -(o: Rat): Rat = this + (-o)
  def unary_- : Rat = new Rat(-num, den)
  def *(o: Rat): Rat =
    if isInteger && o.isInteger then Rat.int(num * o.num) else Rat(num * o.num, den * o.den)
  def /(o: Rat): Rat =
    if o.isZero then throw ArithmeticException("division by zero")
    Rat(num * o.den, den * o.num)

  def compare(o: Rat): Int =
    if den == o.den then num.compare(o.num) else (num * o.den).compare(o.num * den)

  /** The largest multiple of 2^-p that is at most this number. */
  def floorTo(p: Int): Rat =
    if isInteger then this
    else
      val scaled = num << p
      val (q, r) = scaled /% den
      Rat(if r.signum < 0 then q - 1 else q, Rat.BigOne << p)

  /** This number as an Int; it must be an integer. */
  def toIntExact: Int =
    if !isInteger || !num.isValidInt then throw ArithmeticException(s"not a machine integer: $this")
    num.toInt

  override def equals(o: Any): Boolean = o match
    case r: Rat => num == r.num && den == r.den
    case _      => false
  override def hashCode: Int = num.hashCode * 31 + den.hashCode
  override def toString: String = if isInteger then num.toString else s"$num/$den"

object Rat:
  private[drasp] val BigOne = BigInt(1)
  def int(n: BigInt): Rat = new Rat(n, BigOne)
  val Zero: Rat = int(0)
  val One: Rat = int(1)
  val Half: Rat = Rat(1, 2)

  def apply(n: BigInt, d: BigInt): Rat =
    if d.signum == 0 then throw ArithmeticException("zero denominator")
    val g = n.gcd(d)
    val s = if d.signum < 0 then -g else g
    new Rat(n / s, d / s)

  /** 2^k for any integer k. */
  def pow2(k: Int): Rat = if k >= 0 then int(BigOne << k) else Rat(BigOne, BigOne << -k)

  /** "3", "-1/2". */
  def parse(text: String): Rat =
    text.strip.split('/') match
      case Array(n)    => int(BigInt(n.strip))
      case Array(n, d) => Rat(BigInt(n.strip), BigInt(d.strip))
      case _           => throw NumberFormatException(s"not a rational number: $text")
