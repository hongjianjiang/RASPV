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

  /** "3", "-1/2", or a decimal such as "-12.3" or "2.5e-3". */
  def parse(text: String): Rat =
    text.strip.split('/') match
      case Array(n) if n.exists(c => c == '.' || c == 'e' || c == 'E') => decimal(java.math.BigDecimal(n.strip))
      case Array(n)    => int(BigInt(n.strip))
      case Array(n, d) => Rat(BigInt(n.strip), BigInt(d.strip))
      case _           => throw NumberFormatException(s"not a rational number: $text")

  /** A decimal number, exactly. */
  def decimal(x: java.math.BigDecimal): Rat =
    val unscaled = BigInt(x.unscaledValue)
    if x.scale >= 0 then Rat(unscaled, BigInt(10).pow(x.scale)) else int(unscaled * BigInt(10).pow(-x.scale))

  private val exps = java.util.concurrent.ConcurrentHashMap[(Rat, Int), Rat]()

  /** exp(x) rounded to `digits` significant decimal digits (half even): a rational that is the same on every
    * run. It halves x until |x| < 2^-10, sums the Taylor series and squares back, with enough guard digits
    * that only the final rounding matters (squaring m times multiplies the relative error by about 2^m). */
  def exp(x: Rat, digits: Int): Rat =
    require(digits >= 1, "exp needs at least one digit")
    exps.computeIfAbsent((x, digits), _ => computeExp(x, digits))

  private def computeExp(x: Rat, digits: Int): Rat =
    import java.math.{BigDecimal => D, MathContext, RoundingMode}
    if x.isZero then return One
    val magnitude = math.max(0, x.num.abs.bitLength - x.den.bitLength + 1) // |x| < 2^magnitude
    val halvings = magnitude + 10
    val guard = digits + 30 + halvings * 3 / 10 + 1
    val mc = MathContext(guard, RoundingMode.HALF_EVEN)
    val y = D(x.num.bigInteger).divide(D(x.den.bigInteger), mc).divide(D(java.math.BigInteger.TWO.pow(halvings)), mc)
    val eps = D.ONE.movePointLeft(guard + 5)
    var sum = D.ONE
    var term = D.ONE
    var n = 1
    while term.abs.compareTo(eps) > 0 do
      term = term.multiply(y, mc).divide(D.valueOf(n.toLong), mc)
      sum = sum.add(term, mc)
      n += 1
    for _ <- 0 until halvings do sum = sum.multiply(sum, mc)
    decimal(sum.round(MathContext(digits, RoundingMode.HALF_EVEN)))

  /** A decimal approximation with `digits` significant digits, for display. */
  def show(x: Rat, digits: Int = 6): String =
    if x.isInteger then x.num.toString
    else
      import java.math.{BigDecimal => D, MathContext, RoundingMode}
      D(x.num.bigInteger).divide(D(x.den.bigInteger), MathContext(digits, RoundingMode.HALF_EVEN)).stripTrailingZeros
        .toPlainString
