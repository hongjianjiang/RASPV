package raspv.drasp

import scala.collection.mutable
import raspv.crasp.Transformer.{Mat, Npy}
import raspv.util.Json

/** Compiles D-RASP programs into the weights of a causal softmax transformer with ReLU feed-forward layers
  * and without layer normalization: `token` and `pos` are one-hot embeddings, an aggregate with its selectors
  * is an attention head, an element-wise operation is a set of ReLU neurons, and the output is a linear
  * readout.
  *
  * Every coordinate of a variable is kept as an affine map of the residual stream (Affine), so copies, sums
  * and functions of a single categorical variable cost no layer. A comparison becomes a steep step
  * [a >= 0] = relu(2a/g + 3/2) - relu(2a/g + 1/2), where g is a lower bound on -a for a < 0. The bound comes
  * from exact arithmetic: an average of integers with weights W_j (as integers) is a multiple of 1/Z, where
  * Z, the sum of the weights, is at most (number of positions) * max W. The step is 1 for a >= -g/4 and 0
  * for a <= -3g/4, so rounding errors do not change it where g is large enough (MinGap).
  *
  * The rightmost and leftmost selectors have the weights 2^(k+1) and 2^-(k+1): an average of 0/1 values is on
  * the same side of 1/2 as the value at the chosen position, but possibly by only 2^-n. Where a program only
  * compares such an average with 1/2, the head uses 16^(k+1) and 16^-(k+1) instead, which choose the same
  * position and leave every average within 1/15 of 0 or 1 (`sharp`). */
object Compile:
  /** Smallest guaranteed gap below a threshold that double precision resolves with a wide margin. */
  val MinGap: Rat = Rat(BigInt(1), BigInt(10).pow(9))
  val MaxParameters = 100000000L

  final case class Head(query: Mat, key: Mat, value: Mat, out: Mat)
  /** x + (heads of x), then x + relu(x in) out. */
  final case class Layer(heads: List[Head], mlp: Option[(Mat, Mat)])

  /** `outputs` names the columns of the unembedding: "accept" (a word is accepted iff its logit at the last
    * position is positive), or the symbols of a next-symbol program (NextSymbol) with its end symbol.
    * `margins`: every threshold has a gap of at least MinGap on all words of up to `maxLength` letters. */
  final case class Model(alphabet: List[String], maxLength: Int, token: Mat, pos: Option[Mat], layers: List[Layer],
      unembed: Mat, outputs: List[String], endSymbol: Option[String], margins: Boolean, sharpened: Boolean):
    private val index = alphabet.zipWithIndex.map((a, i) => a -> (i + 1)).toMap
    def dModel: Int = token.cols
    def matrices: List[(String, Mat)] =
      ("token_embed", token) :: pos.map("pos_embed" -> _).toList ++ layers.zipWithIndex.flatMap { (l, i) =>
        l.heads.zipWithIndex.flatMap((h, j) => List("query" -> h.query, "key" -> h.key, "value" -> h.value,
          "out" -> h.out).map((n, m) => (s"layer_$i/head_$j/$n", m))) ++
          l.mlp.toList.flatMap((in, out) => List((s"layer_$i/mlp/in", in), (s"layer_$i/mlp/out", out)))
      } :+ ("unembed", unembed)
    def parameters: Long = matrices.map(_._2.size.toLong).sum
    def maxHeads: Int = layers.map(_.heads.length).maxOption.getOrElse(0)
    def mlpWidth: Int = layers.flatMap(_.mlp).map(_._1.cols).maxOption.getOrElse(0)

    private def times(x: Array[Array[Double]], m: Mat): Array[Array[Double]] = x.map { row =>
      val out = new Array[Double](m.cols)
      var i = 0
      while i < m.rows do
        val v = row(i)
        if v != 0 then
          var j = 0
          while j < m.cols do { out(j) += v * m(i, j); j += 1 }
        i += 1
      out
    }

    private def attend(h: Head, x: Array[Array[Double]]): Array[Array[Double]] =
      val (q, k, v) = (times(x, h.query), times(x, h.key), times(x, h.value))
      val root = math.sqrt(h.query.cols.toDouble)
      val mixed = Array.tabulate(x.length) { i =>
        val scores = Array.tabulate(i + 1)(j => q(i).indices.map(c => q(i)(c) * k(j)(c)).sum / root)
        val top = scores.max
        val weights = scores.map(s => math.exp(s - top))
        val z = weights.sum
        Array.tabulate(h.value.cols)(c => (0 to i).map(j => weights(j) * v(j)(c)).sum / z)
      }
      times(mixed, h.out)

    /** The logits by position (0 is BOS) and output. */
    def logits(word: Seq[String]): Array[Array[Double]] =
      if word.length > maxLength then
        throw DraspError(s"a word of length ${word.length}; the transformer reads words of up to $maxLength letters")
      val ids = 0 +: word.map(a => index.getOrElse(a, throw DraspError(s"'$a' is not in the alphabet")))
      var x = ids.zipWithIndex.map((t, i) => Array.tabulate(dModel)(c => token(t, c) + pos.fold(0.0)(_(i, c)))).toArray
      def plus(y: Array[Array[Double]]): Unit = x = x.zip(y).map((a, b) => a.zip(b).map(_ + _))
      for l <- layers do
        val heads = l.heads.map(attend(_, x))
        heads.foreach(plus)
        for (in, out) <- l.mlp do plus(times(times(x, in).map(_.map(math.max(_, 0.0))), out))
      times(x, unembed)

    def accepts(word: Seq[String]): Boolean =
      val y = logits(word)
      endSymbol match
        case None    => y.last(0) > 0
        case Some(e) => (word :+ e).zipWithIndex.forall((s, i) => y(i)(outputs.indexOf(s)) > 0)

    /** The matrices as a .npz archive, with the alphabet, the lengths and the readout as JSON in the uint8
      * array `meta`; cli/drasp/run_transformer.py runs it. */
    def save(path: java.nio.file.Path): Unit =
      val meta = Json.obj("alphabet" -> Json.strs(alphabet), "max_length" -> Json.num(maxLength.toLong),
        "heads" -> Json.Arr(layers.map(l => Json.num(l.heads.length.toLong))), "outputs" -> Json.strs(outputs),
        "end" -> endSymbol.fold(Json.Null)(Json.Str(_)))
      val zip = java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.nio.file.Files.newOutputStream(path)))
      try
        for (name, arr) <- matrices.map((n, m) => (n, Left(m))) :+ ("meta", Right(Json.dumps(meta).getBytes("UTF-8"))) do
          zip.putNextEntry(java.util.zip.ZipEntry(name + ".npy"))
          zip.write(Npy.encode(arr))
          zip.closeEntry()
      finally zip.close()

  /** The transformer of a program for words of up to `maxLength` letters. */
  def compile(program: Program, maxLength: Int): Model =
    val p = Program.prune(program)
    if p.readsPos && maxLength + 1 > p.positions then
      throw Unsupported(s"the program reads pos and has ${p.positions} positions, too few for words of $maxLength letters")
    Compiler(p, maxLength + 1).model()

  /** Coefficients by residual coordinate; coordinate 0 is the constant 1. */
  private type Affine = Map[Int, Rat]
  private val Zero: Affine = Map.empty
  private def const(c: Rat): Affine = if c.isZero then Zero else Map(0 -> c)
  private val One: Affine = const(Rat.One)
  private def sum(terms: Iterable[(Rat, Affine)]): Affine =
    val out = mutable.HashMap.empty[Int, Rat]
    for (c, a) <- terms; (k, v) <- a do out(k) = out.getOrElse(k, Rat.Zero) + c * v
    out.filterNot(_._2.isZero).toMap
  private def neg(a: Affine): Affine = sum(List(Rat.One -> One, -Rat.One -> a)) // of a 0/1 value
  private def shifted(a: Affine, c: Rat): Affine = sum(List(Rat.One -> a, c -> One))
  private def lcm(a: BigInt, b: BigInt): BigInt = a / a.gcd(b) * b
  private def max(a: Rat, b: Rat): Rat = if a >= b then a else b
  private def min(a: Rat, b: Rat): Rat = if a <= b then a else b
  private def abs(a: Rat): Rat = if a.signum < 0 then -a else a
  private def ceil(a: Rat): Int = Math.toIntExact(-(-a).floorTo(0).num.toLong)
  private def floor(a: Rat): Int = Math.toIntExact(a.floorTo(0).num.toLong)

  /** Values that are multiples of 1 / (den * product of the bounds of `sources`): the sums of weights by which
    * averages divide, each named by its aggregate and the position at which the average was taken. */
  private final case class Lattice(den: BigInt, sources: Map[String, BigInt]):
    def join(o: Lattice): Lattice = Lattice(lcm(den, o.den), sources ++ o.sources)
    def gap: Rat = Rat(BigInt(1), den * sources.values.product)
    def isInteger: Boolean = den == 1 && sources.isEmpty
  private val Integers = Lattice(1, Map.empty)

  /** Coordinates of which exactly one is 1 (if it holds them all) and the others are 0. */
  private final class Group { var size = 0 }
  /** A residual coordinate, written at `time` (heads of layer l write at 2l, its neurons at 2l + 1, the
    * embedding at -1). `sharp`: an average within 1/15 of 0 or 1. */
  private final case class Coord(time: Int, lo: Rat, hi: Rat, lattice: Option[Lattice], group: Option[Group] = None,
      sharp: Boolean = false)

  /** A row of a query or key matrix: an affine map with real coefficients. */
  private type Row = mutable.HashMap[Int, Double]
  private final case class HeadPlan(query: Vector[Row], key: Vector[Row], values: Vector[(Affine, Int)])

  private final class Compiler(p: Program, n: Int):
    private val coords = mutable.ArrayBuffer(Coord(-1, Rat.One, Rat.One, Some(Integers)))
    private val heads = mutable.HashMap.empty[Int, mutable.ArrayBuffer[HeadPlan]]
    private val neurons = mutable.HashMap.empty[Int, mutable.ArrayBuffer[(Int, List[(Rat, Affine)])]]
    private val vars = mutable.HashMap.empty[String, Vector[Affine]]
    private val memo = mutable.HashMap.empty[Any, Affine]
    private var margins = true
    private val categorical: Map[String, Int] = p.kinds.collect { case (v, Kind.Categorical(s)) => v -> s }
    private val sharp: mutable.Set[String] = onlyChoices

    private def coord(c: Coord): Int =
      c.group.foreach(_.size += 1)
      coords += c
      coords.length - 1
    private def oneHot(size: Int): Vector[Affine] =
      val g = Group()
      Vector.fill(size)(Map(coord(Coord(-1, Rat.Zero, Rat.One, Some(Integers), Some(g))) -> Rat.One))

    vars(Program.Token) = oneHot(p.alphabet.length + 1)
    if p.readsPos then vars(Program.Pos) = oneHot(n).padTo(p.positions, Zero)

    /** The aggregates with one rightmost or leftmost selector that are read only in comparisons with 1/2. */
    private def onlyChoices: mutable.Set[String] =
      val attention = p.ops.collect { case Op.Select(s, _, _, _: Logits.Attention) => s }.toSet
      val names = p.ops.collect { case Op.Aggregate(a, List(s), _) if attention(s) => a }.toSet
      val other = mutable.Set.from(Program.outputs(p))
      def num(e: NExpr): Unit = e match
        case NExpr.Coord(v, _)      => other += v
        case NExpr.CoordAt(v, _, i) => other += v; num(i)
        case NExpr.Sum(ts)          => ts.foreach(num)
        case NExpr.Scale(_, x)      => num(x)
        case NExpr.Ind(b)           => bool(b)
        case _                      =>
      def bool(b: BExpr): Unit = b match
        case BExpr.Ge(NExpr.Coord(_, _), NExpr.Const(Rat.Half))      =>
        case BExpr.Ge(NExpr.CoordAt(_, _, i), NExpr.Const(Rat.Half)) => num(i)
        case BExpr.Ge(l, r)     => num(l); num(r)
        case BExpr.Eq(l, r)     => num(l); num(r)
        case BExpr.Mod(x, _, _) => num(x)
        case BExpr.Not(x)       => bool(x)
        case BExpr.And(xs)      => xs.foreach(bool)
        case BExpr.Or(xs)       => xs.foreach(bool)
        case BExpr.Bit(v)       => other += v
        case _                  =>
      for op <- p.ops do
        op match
          case Op.Select(_, q, k, _)  => other += q; other += k
          case Op.Aggregate(_, _, v)  => other += v
          case Op.ElementWise(_, _, Output.OneHot(_, i)) => num(i)
          case Op.ElementWise(_, _, Output.Numerical(parts)) =>
            parts.foreach { case Part.Scalar(e) => num(e); case Part.Copy(v) => other += v }
      mutable.Set.from(names -- other)

    private def time(a: Affine): Int = a.keysIterator.map(coords(_).time).maxOption.getOrElse(-1)
    private def isSharp(a: Affine): Boolean = a.keysIterator.exists(coords(_).sharp)

    /** The least and greatest value of an affine map, given the ranges of its coordinates. */
    private def range(a: Affine): (Rat, Rat) =
      var lo = a.getOrElse(0, Rat.Zero)
      var hi = lo
      val groups = mutable.HashMap.empty[Group, List[Rat]]
      for (k, c) <- a if k != 0 do
        val x = coords(k)
        x.group match
          case Some(g) => groups(g) = c :: groups.getOrElse(g, Nil)
          case None =>
            lo = lo + min(c * x.lo, c * x.hi)
            hi = hi + max(c * x.lo, c * x.hi)
      for (g, cs) <- groups do
        val all = if cs.length < g.size then Rat.Zero :: cs else cs
        lo = lo + all.reduce(min)
        hi = hi + all.reduce(max)
      (lo, hi)

    private def lattice(a: Affine): Option[Lattice] =
      a.foldLeft(Option(Integers)) { case (acc, (k, c)) =>
        for l <- acc; x <- coords(k).lattice yield l.join(Lattice((c / Rat.int(x.den)).den, x.sources))
      }

    // -- feed-forward layers ----------------------------------------------------------

    /** A new coordinate with the value sum c relu(a) over the parts (c, a). */
    private def relus(parts: List[(Rat, Affine)], lo: Rat, hi: Rat, l: Option[Lattice], group: Option[Group] = None,
        sharp: Boolean = false): Affine =
      val after = parts.map((_, a) => time(a)).max + 1
      val t = if after % 2 == 0 then after + 1 else after
      val k = coord(Coord(t, lo, hi, l, group, sharp))
      neurons.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += ((k, parts))
      Map(k -> Rat.One)
    private def bit(parts: List[(Rat, Affine)], group: Option[Group] = None): Affine =
      relus(parts, Rat.Zero, Rat.One, Some(Integers), group)

    /** [a >= 0] */
    private def step(a: Affine): Affine =
      val (lo, hi) = range(a)
      if lo.signum >= 0 then One
      else if hi.signum < 0 then Zero
      else
        val known =
          if isSharp(a) then // an average within 1/15 of 0 or 1, minus 1/2 (onlyChoices)
            Some(Rat(BigInt(1), BigInt(4)))
          else lattice(a).map(_.gap)
        val g = known.filter(_ >= MinGap).getOrElse { margins = false; MinGap }
        val steep = Rat.int(2) / g
        bit(List(Rat.One -> sum(List(steep -> a, Rat(BigInt(3), BigInt(2)) -> One)),
          -Rat.One -> sum(List(steep -> a, Rat.Half -> One))))

    /** [a = c] for an integer a */
    private def spike(a: Affine, c: Int, group: Option[Group] = None): Affine =
      bit(List((1, 1), (-2, 0), (1, -1)).map((w, d) => Rat.int(w) -> shifted(a, Rat.int(d - c))), group)
    private def equal(a: Affine, c: Int): Affine =
      val (lo, hi) = range(a)
      val x = Rat.int(c)
      if x < lo || x > hi then Zero
      else if lo == hi then One
      else if lo.isZero && hi == Rat.One then if c == 1 then a else neg(a)
      else spike(a, c)
    private def integer(a: Affine, what: => String): Affine =
      if !lattice(a).exists(_.isInteger) || isSharp(a) then throw Unsupported(s"$what is not known to be an integer")
      a

    /** The conjunction of 0/1 values. */
    private def conj(xs: List[Affine]): Affine =
      if xs.exists(range(_)._2.signum <= 0) then Zero
      else
        xs.filter(range(_)._1 < Rat.One).distinct match
          case Nil     => One
          case List(x) => x
          case ys      => bit(List(Rat.One -> sum((Rat.int(1 - ys.length) -> One) :: ys.map(Rat.One -> _))))

    // -- expressions ------------------------------------------------------------------

    /** A function of one categorical variable: a table over its one-hot vector, without a layer. */
    private def table(v: String, f: (String => Interpreter.Value) => Rat): Affine =
      val size = categorical(v)
      val reach = (0 until size).filter(x => vars(v)(x).nonEmpty)
      val values = reach.map(x => f(_ => Interpreter.Cat(x, size)))
      val base = values.groupBy(identity).maxBy(_._2.length)._1
      sum((base -> One) :: reach.zip(values).toList.collect { case (x, y) if y != base => (y - base) -> vars(v)(x) })
    private def single(vs: Set[String]): Option[String] =
      if vs.size == 1 && categorical.contains(vs.head) then Some(vs.head) else None

    private def num(e: NExpr): Affine = memo.getOrElseUpdate(e, single(Program.variables(e)) match
      case Some(v) => table(v, Interpreter.num(e, _))
      case None =>
        e match
          case NExpr.Const(x)         => const(x)
          case NExpr.Coord(v, c)      => vars(v)(c)
          case NExpr.CoordAt(v, b, i) => select(v, b, i)
          case NExpr.Index(v)         => table(v, Interpreter.num(e, _))
          case NExpr.Sum(ts)          => sum(ts.map(Rat.One -> num(_)))
          case NExpr.Scale(f, x)      => sum(List(f -> num(x)))
          case NExpr.Ind(b)           => bool(b))

    private def bool(b: BExpr): Affine = memo.getOrElseUpdate(b, single(Program.variables(b)) match
      case Some(v) => table(v, env => if Interpreter.bool(b, env) then Rat.One else Rat.Zero)
      case None =>
        b match
          case BExpr.Const(x) => if x then One else Zero
          case BExpr.Is(v, k) => vars(v)(k)
          case BExpr.Bit(v) =>
            val a = vars(v)(0)
            val (lo, hi) = range(a)
            if lattice(a).exists(_.isInteger) && lo.signum >= 0 && hi <= Rat.One then a else step(shifted(a, -Rat.Half))
          case BExpr.Ge(l, r) => step(sum(List(Rat.One -> num(l), -Rat.One -> num(r))))
          case BExpr.Eq(l, r) =>
            val a = sum(List(Rat.One -> num(l), -Rat.One -> num(r)))
            conj(List(step(a), step(sum(List(-Rat.One -> a)))))
          case BExpr.Mod(x, m, r) =>
            val a = integer(num(x), "the argument of mod")
            val (lo, hi) = range(a)
            sum((ceil(lo) to floor(hi)).filter(Math.floorMod(_, m) == r).map(c => Rat.One -> equal(a, c)))
          case BExpr.Not(x)  => neg(bool(x))
          case BExpr.And(xs) => conj(merged(xs, BExpr.And(_)))
          case BExpr.Or(xs)  => neg(conj(merged(xs, BExpr.Or(_)).map(neg))))

    /** The operands of a conjunction or disjunction, where those that read the same categorical variable only
      * become one table. */
    private def merged(xs: List[BExpr], join: List[BExpr] => BExpr): List[Affine] =
      val (one, many) = xs.partition(x => single(Program.variables(x)).isDefined)
      many.map(bool) ++ one.groupBy(x => Program.variables(x).head).toList.sortBy(_._1).map((_, ys) => bool(join(ys)))

    /** Coordinate base + i of v for a computed i: the sum over the values c of i of relu(x_c - B [i != c]),
      * and the same for -x_c, where |x_c| <= B. */
    private def select(v: String, base: Int, i: NExpr): Affine =
      val at = integer(num(i), s"an index of $v")
      val (lo, hi) = range(at)
      val xs = vars(v)
      val chosen = (math.max(0, base + ceil(lo)) to math.min(xs.length - 1, base + floor(hi))).toList
      val table = single(Program.variables(i))
      val parts = chosen.flatMap { c =>
        val here = if table.isDefined then bool(BExpr.Eq(i, NExpr.Const(Rat.int(c - base)))) else equal(at, c - base)
        val (l, h) = range(xs(c))
        val off = sum(List(-max(Rat.One, max(abs(l), abs(h))) -> neg(here)))
        (Rat.One -> sum(List(Rat.One -> xs(c), Rat.One -> off))) ::
          (if l.signum < 0 then List(-Rat.One -> sum(List(-Rat.One -> xs(c), Rat.One -> off))) else Nil)
      }
      if parts.isEmpty then throw Unsupported(s"an index of $v is out of range")
      val ranges = chosen.map(c => range(xs(c)))
      val l = chosen.map(c => lattice(xs(c))).reduce((a, b) => for x <- a; y <- b yield x.join(y))
      relus(parts, ranges.map(_._1).foldLeft(Rat.Zero)(min), ranges.map(_._2).foldLeft(Rat.Zero)(max), l,
        sharp = sharp(v))

    /** The values that an integer expression can take, over all values of the parts of a sum (None: unknown);
      * pos takes only the positions of words that the transformer reads. */
    private def reachable(e: NExpr): Option[Set[Rat]] = e match
      case NExpr.Const(x)    => Some(Set(x))
      case NExpr.Index(v)    => Some(vars(v).indices.filter(vars(v)(_).nonEmpty).map(Rat.int(_)).toSet)
      case NExpr.Ind(_)      => Some(Set(Rat.Zero, Rat.One))
      case NExpr.Scale(f, x) => reachable(x).map(_.map(f * _))
      case NExpr.Sum(ts) =>
        ts.map(reachable).foldLeft(Option(Set(Rat.Zero))) { (acc, r) =>
          for xs <- acc; ys <- r; if xs.size.toLong * ys.size <= 1000000 yield for x <- xs; y <- ys yield x + y
        }
      case _ => None

    private def elementWise(name: String, output: Output): Unit = vars(name) = output match
      case Output.Numerical(parts) =>
        parts.toVector.flatMap { case Part.Scalar(e) => Vector(num(e)); case Part.Copy(v) => vars(v) }
      case Output.OneHot(size, e) =>
        val i = integer(num(e), s"the index of $name")
        val (lo, hi) = range(i)
        val values = reachable(e)
        val g = Group()
        Vector.tabulate(size) { c =>
          val x = Rat.int(c)
          if x < lo || x > hi || values.exists(!_(x)) then Zero else spike(i, c, Some(g))
        }

    // -- attention --------------------------------------------------------------------

    /** The logits of a selector on categorical variables (None for -inf), and a bound on the sum of its
      * weights, scaled to integers, over the n positions. */
    private def finite(s: Op.Select, factor: Int): ((Int, Int) => Option[Double], BigInt) =
      val log2 = math.log(2)
      s.logits match
        case Logits.Shift(d) => ((q, k) => if k == math.max(0, q - d) then Some(0.0) else None, BigInt(1))
        case a: Logits.Attention =>
          val tokens = p.alphabet.length + 1
          def codes(v: String, bits: List[String], byToken: Map[String, Set[Int]]) =
            val cache = mutable.HashMap.empty[Int, (Int, Array[Boolean])]
            (c: Int) => cache.getOrElseUpdate(c, Code.decode(c, bits, byToken, tokens, p.positions))
          val (qs, ks) = (codes(s.query, a.queryBits, a.queryByToken), codes(s.key, a.keyBits, a.keyByToken))
          val f = (q: Int, k: Int) =>
            val ((i, beta), (j, gamma)) = (qs(q), ks(k))
            if j == i then Some(if a.leftmost then -(i + 1) * factor * log2 else 0.0)
            else if j < i && Interpreter.score(a.score, beta, gamma) then
              Some((if a.leftmost then -(j + 1) else j + 1) * factor * log2)
            else None
          (f, BigInt(2).pow(n + 1))
        case b: Logits.Bilinear =>
          val (qd, kd) = (categorical(s.query), categorical(s.key))
          val cache = mutable.HashMap.empty[(Int, Int), Rat]
          def weight(q: Int, k: Int): Rat = cache.getOrElseUpdate((q, k),
            Rat.exp(Interpreter.bilinearLogit(b, Interpreter.Cat(q, qd), Interpreter.Cat(k, kd)), b.digits))
          val all = for q <- live(s.query); k <- live(s.key) yield weight(q, k)
          val den = all.map(_.den).foldLeft(BigInt(1))(lcm)
          val largest = all.map(w => (w * Rat.int(den)).num).max
          // The logarithm of the interpreter's rounded weight, so that the head has exactly its weights.
          ((q, k) => { val w = weight(q, k); if w.isZero then None else Some(ln(w)) }, largest * n)

    private def ln(x: Rat): Double =
      def big(v: BigInt): Double =
        val shift = math.max(0, v.bitLength - 1000)
        math.log((v >> shift).toDouble) + shift * math.log(2)
      big(x.num) - big(x.den)

    /** The values of a categorical variable that occur on words of at most n - 1 letters. */
    private def live(v: String): Vector[Int] = vars(v).indices.filter(vars(v)(_).nonEmpty).toVector

    private def row(terms: Iterable[(Double, Affine)]): Row =
      val out: Row = mutable.HashMap.empty
      for (c, a) <- terms; (k, v) <- a do out(k) = out.getOrElse(k, 0.0) + c * toDouble(v)
      out

    private def aggregate(name: String, sels: List[Op.Select], value: String): Unit =
      val inputs = vars(value)
      val choice = sharp(name) && inputs.forall { a =>
        val (lo, hi) = range(a)
        lo.signum >= 0 && hi <= Rat.One && lattice(a).exists(_.isInteger) && !isSharp(a)
      }
      if !choice then sharp -= name
      val coded = sels.map { s =>
        s.logits match
          case _: Logits.Bilinear if !categorical.contains(s.query) || !categorical.contains(s.key) => None
          case _ => Some(finite(s, if choice then 4 else 1))
      }
      val tables = sels.zip(coded).map((s, c) => c.map { (f, _) =>
        val (qs, ks) = (live(s.query), live(s.key))
        (qs, ks, qs.map(q => ks.map(k => f(q, k))))
      })
      // -inf is a logit so low that it loses by 80 whatever the other selectors add.
      val spans = sels.zip(tables).map {
        case (_, Some((_, _, m))) =>
          val xs = m.iterator.flatten.flatten
          val (lo, hi) = xs.foldLeft((Double.PositiveInfinity, Double.NegativeInfinity))((a, x) =>
            (math.min(a._1, x), math.max(a._2, x)))
          if lo > hi then (0.0, 0.0) else (lo, hi)
        case (s, None) =>
          val b = s.logits.asInstanceOf[Logits.Bilinear]
          def size(v: String) = vars(v).map { a => val (lo, hi) = range(a); toDouble(max(abs(lo), abs(hi))) }
          val (qs, ks) = (size(s.query), size(s.key))
          val bound = math.abs(toDouble(b.scale)) * (b.matrix.fold(0.0)(_.zip(qs).map((r, q) =>
            r.zip(ks).map((x, k) => math.abs(toDouble(x)) * q * k).sum).sum) +
            b.keyBias.fold(0.0)(_.zip(ks).map((x, k) => math.abs(toDouble(x)) * k).sum))
          (-bound, bound)
      }
      val drop = spans.map((lo, hi) => hi - lo).sum + 80
      val query, key = Vector.newBuilder[Row]
      for ((s, t), (lo, _)) <- sels.zip(tables).zip(spans) do
        t match
          case Some((qs, ks, m)) =>
            val masked = m.map(_.map(_.getOrElse(lo - drop)))
            if qs.length <= ks.length then
              for (q, r) <- qs.zipWithIndex do
                query += row(List(1.0 -> vars(s.query)(q)))
                key += row(ks.zipWithIndex.map((k, c) => masked(r)(c) -> vars(s.key)(k)))
            else
              for (k, c) <- ks.zipWithIndex do
                query += row(qs.zipWithIndex.map((q, r) => masked(r)(c) -> vars(s.query)(q)))
                key += row(List(1.0 -> vars(s.key)(k)))
          case None =>
            val b = s.logits.asInstanceOf[Logits.Bilinear]
            for (k, c) <- vars(s.key).zipWithIndex do
              query += row(b.keyBias.map(v => toDouble(b.scale * v(c)) -> One).toList ++
                b.matrix.toList.flatMap(m => vars(s.query).zipWithIndex.map((q, r) => toDouble(b.scale * m(r)(c)) -> q)))
              key += row(List(1.0 -> k))
      val (qs, ks) = (query.result(), key.result())
      // What the head reads: the coordinates of the two rows and of the values.
      val after = ((qs ++ ks).flatMap(_.keysIterator.map(coords(_).time)) ++ inputs.map(time)).maxOption.getOrElse(-1) + 1
      val t = if after % 2 == 0 then after else after + 1
      // An average divides by the sum of its weights; a head that reads a single position copies its value.
      val bound: Option[BigInt] = if sels.isEmpty then Some(n) else
        if coded.forall(_.isDefined) then Some(
          if sels.exists(_.logits.isInstanceOf[Logits.Shift]) then BigInt(1) else coded.flatten.map(_._2).product)
        else None
      def of(a: Affine): Option[Lattice] = for z <- bound; l <- lattice(a); if !isSharp(a)
        r <- if z == 1 then Some(Lattice(l.den, l.sources.map((s, b) => s"$name/$s" -> b)))
          else if l.sources.isEmpty then Some(Lattice(l.den, Map((if sels.isEmpty then "" else name) -> z)))
          else None
      yield r
      val written = mutable.LinkedHashMap.empty[Affine, Int]
      vars(name) = inputs.map { a =>
        if a.keysIterator.forall(_ == 0) then a // a constant is its own average
        else
          val (lo, hi) = range(a)
          Map(written.getOrElseUpdate(a, coord(Coord(t, lo, hi, of(a), sharp = choice))) -> Rat.One)
      }
      if written.nonEmpty then
        heads.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += HeadPlan(qs, ks, written.toVector)

    // -- weights ----------------------------------------------------------------------

    private def toDouble(x: Rat): Double =
      if x.num.bitLength < 53 && x.den.bitLength < 53 then x.num.toDouble / x.den.toDouble
      else java.math.BigDecimal(x.num.bigInteger).divide(java.math.BigDecimal(x.den.bigInteger),
        java.math.MathContext.DECIMAL64).doubleValue

    def model(): Model =
      val selects = mutable.HashMap.empty[String, Op.Select]
      for op <- p.evaluated do
        op match
          case s: Op.Select                 => selects(s.name) = s
          case Op.Aggregate(a, sels, v)     => aggregate(a, sels.map(selects), v)
          case Op.ElementWise(a, _, output) => elementWise(a, output)
      if p.symbols.isDefined then throw Unsupported("compile covers programs that accept words, not symbol outputs")
      val readout: Vector[Affine] = p.next match
        case None => Vector(sum(List(Rat.int(2) -> vars(p.output)(0), -Rat.One -> One))) // positive iff output > 1/2
        case Some(nx) => nx.outputs.indices.toVector.map(c => sum((nx.bias(c) -> One) ::
          nx.terms.flatMap(t => vars(t.input).zip(t.matrix).map((a, r) => r(c) -> a))))
      // The readout of a 0/1 output is 1 or -1; other readouts can come arbitrarily close to 0.
      if p.next.isDefined || !lattice(vars(p.output)(0)).exists(_.isInteger) then margins = false
      val d = coords.length
      val depth = (heads.keysIterator ++ neurons.keysIterator).maxOption.fold(0)(_ / 2 + 1)
      // Neurons with the same input are one neuron.
      val mlps = Vector.tabulate(depth) { l =>
        val rows = mutable.LinkedHashMap.empty[Affine, mutable.ArrayBuffer[(Int, Rat)]]
        for (k, parts) <- neurons.getOrElse(2 * l + 1, Nil); (c, a) <- parts do
          rows.getOrElseUpdate(a, mutable.ArrayBuffer.empty) += ((k, c))
        rows
      }
      val plans = Vector.tabulate(depth)(l => heads.getOrElse(2 * l, mutable.ArrayBuffer.empty[HeadPlan]))
      val size = d.toLong * (p.alphabet.length + 1 + (if p.readsPos then n else 0) + readout.length +
        mlps.map(2L * _.size).sum + plans.flatten.map(h => 2L * math.max(1, h.query.length) + 2L * h.values.length).sum)
      if size > MaxParameters then
        throw Unsupported(s"the transformer would have $size parameters (d_model $d), more than $MaxParameters")
      def columns(xs: Seq[Affine]): Mat =
        val m = Mat(d, xs.length)
        for (a, j) <- xs.zipWithIndex; (k, v) <- a do m(k, j) = toDouble(v)
        m
      def rowsAsColumns(xs: Seq[Row], scale: Double): Mat =
        val m = Mat(d, math.max(1, xs.length))
        for (a, j) <- xs.zipWithIndex; (k, v) <- a do m(k, j) = v * scale
        m
      val layers = List.tabulate(depth) { l =>
        val hs = plans(l).toList.map { h =>
          val out = Mat(h.values.length, d)
          for ((_, k), r) <- h.values.zipWithIndex do out(r, k) = 1
          // Attention divides the logits by the square root of the key size.
          Head(rowsAsColumns(h.query, math.sqrt(math.max(1, h.query.length).toDouble)), rowsAsColumns(h.key, 1),
            columns(h.values.map(_._1)), out)
        }
        val mlp = if mlps(l).isEmpty then None else
          val out = Mat(mlps(l).size, d)
          for ((_, outs), r) <- mlps(l).iterator.zipWithIndex; (k, c) <- outs do out(r, k) += toDouble(c)
          Some((columns(mlps(l).keysIterator.toVector), out))
        Layer(hs, mlp)
      }
      def embedding(v: String, rows: Int): Mat =
        val m = Mat(rows, d)
        for i <- 0 until rows; k <- vars(v)(i).keysIterator do m(i, k) = 1
        m
      val token = embedding(Program.Token, p.alphabet.length + 1)
      for i <- 0 until token.rows do token(i, 0) = 1
      Model(p.alphabet, n - 1, token, if p.readsPos then Some(embedding(Program.Pos, n)) else None, layers,
        columns(readout), p.next.fold(List("accept"))(_.outputs), p.next.map(_.end), margins, sharp.nonEmpty)
