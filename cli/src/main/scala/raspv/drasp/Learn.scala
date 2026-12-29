package raspv.drasp

import scala.util.Random

/** A learner for D-RASP programs: simulated annealing over a two-layer template whose attention weights are
  * powers of two, scored exactly on the samples.
  *
  * For T = 1 + |alphabet| token values (0 is BOS), the template is:
  *  - layer 1: `heads1` heads, each the average of the token's one-hot vector, with a selector on the query
  *    and key tokens (logit A(q, k) log 2 with A in [-range, range]; A = 0 is the uniform average) or a
  *    shift to the previous position or the one before it (BOS selects itself);
  *  - `features` threshold units f_j = [w . x + b >= 0] (or > 0), where x holds the layer-1 averages, the
  *    token's one-hot vector and [pos mod 2 = 0], [pos mod 3 = 0], [pos mod 3 = 1], with integer weights in
  *    [-range, range];
  *  - layer 2: `heads2` heads, each the average of the vector (f_1, ..., f_F), with the same selectors;
  *  - the output: a conjunction of up to `outputs` threshold units over all of these at the last position.
  *
  * The search minimizes the balanced error on the samples and then the number of nonzero parameters. Scoring
  * is exact: a threshold unit compares a sum of fractions with 0, in floating point where the sum is far from
  * 0 and in integers otherwise. The learned program is a D-RASP program (Program) whose Bilinear selectors
  * have scale ln 2 (Ln2) and integer logits, so that their weights are exactly the powers of two that the
  * search used. */
object Learn:
  /** ln 2 to 40 digits. As the scale of a Bilinear selector with integer logits A and 12 significant
    * digits, Rat.exp(A Ln2, 12) is exactly 2^A for |A| <= 16. */
  val Ln2: Rat = Rat(BigInt("6931471805599453094172321214581765680755"), BigInt(10).pow(40))
  val Digits = 12
  /** The position terms of threshold units: [pos mod 2 = 0], [pos mod 3 = 0], [pos mod 3 = 1]. */
  val Mods: Vector[(Int, Int)] = Vector((2, 0), (3, 0), (3, 1))

  final case class Config(heads1: Int = 2, features: Int = 3, heads2: Int = 2, outputs: Int = 2, range: Int = 2,
      iters: Int = 20000, restarts: Int = 4, seed: Int = 0, positions: Int = 301):
    require(heads1 >= 0 && features >= 0 && heads2 >= 0 && outputs >= 1 && range >= 1 && range <= 8)

  /** Samples: nonempty words over the alphabet with labels, as flat arrays of positions (BOS included). */
  final class Data(val alphabet: List[String], samples: Seq[(IndexedSeq[String], Boolean)]):
    val t: Int = alphabet.length + 1
    val n: Int = samples.length
    require(samples.forall(_._1.nonEmpty), "the D-RASP learner takes nonempty words")
    private val index = alphabet.zipWithIndex.map((a, i) => a -> (i + 1)).toMap
    val labels: Array[Boolean] = samples.map(_._2).toArray
    val positives: Int = labels.count(identity)
    val start: Array[Int] = new Array[Int](n)
    val len: Array[Int] = new Array[Int](n)
    val total: Int =
      var p = 0
      for (w, i) <- samples.map(_._1).zipWithIndex do
        start(i) = p; len(i) = w.length + 1; p += w.length + 1
      p
    val tok: Array[Int] = new Array[Int](total)
    val prevTok: Array[Int] = new Array[Int](total)
    val prev2Tok: Array[Int] = new Array[Int](total)
    val posIdx: Array[Int] = new Array[Int](total)
    val cnt: Array[Int] = new Array[Int](total * t)
    for (w, i) <- samples.map(_._1).zipWithIndex do
      val s = start(i)
      for k <- 0 to w.length do
        val p = s + k
        tok(p) = if k == 0 then 0 else index.getOrElse(w(k - 1), throw DraspError(s"'${w(k - 1)}' is not a letter"))
        prevTok(p) = if k == 0 then 0 else tok(p - 1)
        prev2Tok(p) = if k <= 1 then 0 else tok(p - 2)
        posIdx(p) = k
        for c <- 0 until t do cnt(p * t + c) = (if k == 0 then 0 else cnt((p - 1) * t + c)) + (if tok(p) == c then 1 else 0)
    def last(w: Int): Int = start(w) + len(w) - 1

  /** The parameters of the template. */
  final class Params(val c: Config, val t: Int):
    val kind1: Array[Int] = new Array[Int](c.heads1) // 0: token selector, 1, 2: shift by 1, 2 positions
    val a1: Array[Array[Array[Int]]] = Array.ofDim[Int](c.heads1, t, t)
    val fw: Array[Array[Array[Int]]] = Array.ofDim[Int](c.features, c.heads1, t)
    val fu: Array[Array[Int]] = Array.ofDim[Int](c.features, t)
    val fm: Array[Array[Int]] = Array.ofDim[Int](c.features, Mods.length)
    val fb: Array[Int] = new Array[Int](c.features)
    val fs: Array[Boolean] = new Array[Boolean](c.features)
    val kind2: Array[Int] = new Array[Int](c.heads2)
    val a2: Array[Array[Array[Int]]] = Array.ofDim[Int](c.heads2, t, t)
    val ow1: Array[Array[Array[Int]]] = Array.ofDim[Int](c.outputs, c.heads1, t)
    val ow2: Array[Array[Array[Int]]] = Array.ofDim[Int](c.outputs, c.heads2, c.features)
    val of: Array[Array[Int]] = Array.ofDim[Int](c.outputs, c.features)
    val ou: Array[Array[Int]] = Array.ofDim[Int](c.outputs, t)
    val om: Array[Array[Int]] = Array.ofDim[Int](c.outputs, Mods.length)
    val ob: Array[Int] = new Array[Int](c.outputs)
    val os: Array[Boolean] = new Array[Boolean](c.outputs)
    val on: Array[Boolean] = new Array[Boolean](c.outputs)

    def copy: Params =
      val p = Params(c, t)
      def c3(a: Array[Array[Array[Int]]], b: Array[Array[Array[Int]]]): Unit =
        for i <- a.indices; j <- a(i).indices do System.arraycopy(a(i)(j), 0, b(i)(j), 0, a(i)(j).length)
      def c2(a: Array[Array[Int]], b: Array[Array[Int]]): Unit =
        for i <- a.indices do System.arraycopy(a(i), 0, b(i), 0, a(i).length)
      System.arraycopy(kind1, 0, p.kind1, 0, kind1.length); c3(a1, p.a1); c3(fw, p.fw); c2(fu, p.fu); c2(fm, p.fm)
      System.arraycopy(fb, 0, p.fb, 0, fb.length); System.arraycopy(fs, 0, p.fs, 0, fs.length)
      System.arraycopy(kind2, 0, p.kind2, 0, kind2.length); c3(a2, p.a2); c3(ow1, p.ow1); c3(ow2, p.ow2)
      c2(of, p.of); c2(ou, p.ou); c2(om, p.om); System.arraycopy(ob, 0, p.ob, 0, ob.length)
      System.arraycopy(os, 0, p.os, 0, os.length); System.arraycopy(on, 0, p.on, 0, on.length)
      p

    /** Which layer-1 heads, features and layer-2 heads the output reads. */
    def used: (Set[Int], Set[Int], Set[Int]) =
      val units = (0 until c.outputs).filter(on(_))
      val h2 = (for u <- units; h <- 0 until c.heads2 if ow2(u)(h).exists(_ != 0) yield h).toSet
      val feats =
        (for u <- units; k <- 0 until c.features if of(u)(k) != 0 || h2.exists(h => ow2(u)(h)(k) != 0) yield k).toSet
      val h1 = (for h <- 0 until c.heads1
          if units.exists(u => ow1(u)(h).exists(_ != 0)) || feats.exists(j => fw(j)(h).exists(_ != 0)) yield h).toSet
      (h1, feats, h2)

    /** The number of nonzero parameters that the output reads, and of the heads and units it uses. */
    def size: Int =
      val (h1, feats, h2) = used
      val units = (0 until c.outputs).filter(on(_))
      def nz(a: Array[Int]) = a.count(_ != 0)
      units.length + h1.size + feats.size + h2.size +
        h1.toSeq.map(h => if kind1(h) == 0 then a1(h).map(nz).sum else 0).sum +
        feats.toSeq.map(j => fw(j).map(nz).sum + nz(fu(j)) + nz(fm(j)) + (if fb(j) != 0 then 1 else 0)).sum +
        h2.toSeq.map(h => if kind2(h) == 0 then a2(h).map(nz).sum else 0).sum +
        units.map(u => ow1(u).map(nz).sum + ow2(u).map(nz).sum + nz(of(u)) + nz(ou(u)) + nz(om(u)) +
          (if ob(u) != 0 then 1 else 0)).sum

  private inline def modTerm(m: Int, p: Int): Int =
    val (mod, r) = Mods(m)
    if Math.floorMod(p, mod) == r then 1 else 0

  /** The sign of sum_h g(h) / z(h) + l (z(h) > 0), exactly. */
  private def sign(g: Array[Long], z: Array[Long], k: Int, l: Long): Int =
    var d = l.toDouble
    var i = 0
    while i < k do
      if g(i) != 0 then d += g(i).toDouble / z(i).toDouble
      i += 1
    if d > 1e-9 then 1
    else if d < -1e-9 then -1
    else
      var num = BigInt(l)
      var den = BigInt(1)
      i = 0
      while i < k do
        if g(i) != 0 then
          num = num * z(i) + BigInt(g(i)) * den
          den = den * z(i)
        i += 1
      num.signum

  /** The template evaluated on the samples, with caches by layer. */
  final class Eval(val d: Data, val p: Params):
    private val c = p.c
    private val t = d.t
    private val R = c.range
    val n1: Array[Array[Long]] = Array.ofDim[Long](c.heads1, d.total * t)
    val z1: Array[Array[Long]] = Array.ofDim[Long](c.heads1, d.total)
    val f: Array[Array[Boolean]] = Array.ofDim[Boolean](c.features, d.total)
    /** Per word: the number of positions with token c where feature k holds, and feature k one position
      * before the last. */
    val fc: Array[Array[Int]] = Array.ofDim[Int](c.features, d.n * t)
    val fprev: Array[Array[Boolean]] = Array.ofDim[Boolean](c.features, d.n)
    val out: Array[Boolean] = new Array[Boolean](d.n)
    var falsePos = 0
    var falseNeg = 0
    private val gs = new Array[Long](c.heads1 + c.heads2)
    private val zs = new Array[Long](c.heads1 + c.heads2)

    def all(): Unit =
      for h <- 0 until c.heads1 do layer1(h)
      for j <- 0 until c.features do feature(j)
      outputs()

    def layer1(h: Int): Unit =
      val nn = n1(h)
      val zz = z1(h)
      val a = p.a1(h)
      var pp = 0
      while pp < d.total do
        val base = pp * t
        if p.kind1(h) != 0 then
          val back = if p.kind1(h) == 1 then d.prevTok(pp) else d.prev2Tok(pp)
          var cc = 0
          while cc < t do { nn(base + cc) = if back == cc then 1L else 0L; cc += 1 }
          zz(pp) = 1L
        else
          val row = a(d.tok(pp))
          var z = 0L
          var cc = 0
          while cc < t do
            val v = (1L << (row(cc) + R)) * d.cnt(base + cc)
            nn(base + cc) = v
            z += v
            cc += 1
          zz(pp) = z
        pp += 1

    def feature(j: Int): Unit =
      val fj = f(j)
      val w = p.fw(j)
      var pp = 0
      while pp < d.total do
        val base = pp * t
        var h = 0
        while h < c.heads1 do
          val wh = w(h)
          val nn = n1(h)
          var g = 0L
          var cc = 0
          while cc < t do { if wh(cc) != 0 then g += wh(cc) * nn(base + cc); cc += 1 }
          gs(h) = g
          zs(h) = z1(h)(pp)
          h += 1
        var l = (p.fu(j)(d.tok(pp)) + p.fb(j)).toLong
        var m = 0
        while m < Mods.length do { if p.fm(j)(m) != 0 then l += p.fm(j)(m) * modTerm(m, d.posIdx(pp)); m += 1 }
        val s = sign(gs, zs, c.heads1, l)
        fj(pp) = if p.fs(j) then s > 0 else s >= 0
        pp += 1
      val fcj = fc(j)
      java.util.Arrays.fill(fcj, 0)
      for wi <- 0 until d.n do
        val s0 = d.start(wi)
        for k <- 0 until d.len(wi) do
          val pp2 = s0 + k
          if fj(pp2) then fcj(wi * t + d.tok(pp2)) += 1
        fprev(j)(wi) = fj(s0 + math.max(0, d.len(wi) - 2))

    def outputs(): Unit =
      falsePos = 0
      falseNeg = 0
      for wi <- 0 until d.n do
        val pp = d.last(wi)
        val q = d.tok(pp)
        var accept = true
        var u = 0
        while accept && u < c.outputs do
          if p.on(u) then
            var k = 0
            var h = 0
            while h < c.heads1 do
              val wh = p.ow1(u)(h)
              var g = 0L
              var cc = 0
              while cc < t do { if wh(cc) != 0 then g += wh(cc) * n1(h)(pp * t + cc); cc += 1 }
              gs(k) = g; zs(k) = z1(h)(pp); k += 1
              h += 1
            h = 0
            while h < c.heads2 do
              val wh = p.ow2(u)(h)
              var g = 0L
              var z = 0L
              if wh.exists(_ != 0) then
                if p.kind2(h) == 1 then
                  var j = 0
                  while j < c.features do { if wh(j) != 0 && fprev(j)(wi) then g += wh(j); j += 1 }
                  z = 1L
                else
                  val row = p.a2(h)(q)
                  var cc = 0
                  while cc < t do { z += (1L << (row(cc) + R)) * d.cnt(pp * t + cc); cc += 1 }
                  var j = 0
                  while j < c.features do
                    if wh(j) != 0 then
                      var s = 0L
                      cc = 0
                      while cc < t do { s += (1L << (row(cc) + R)) * fc(j)(wi * t + cc); cc += 1 }
                      g += wh(j) * s
                    j += 1
              else z = 1L
              gs(k) = g; zs(k) = z; k += 1
              h += 1
            var l = (p.ou(u)(q) + p.ob(u)).toLong
            var j = 0
            while j < c.features do { if p.of(u)(j) != 0 && f(j)(pp) then l += p.of(u)(j); j += 1 }
            var m = 0
            while m < Mods.length do { if p.om(u)(m) != 0 then l += p.om(u)(m) * modTerm(m, d.posIdx(pp)); m += 1 }
            val s = sign(gs, zs, k, l)
            accept = if p.os(u) then s > 0 else s >= 0
          u += 1
        out(wi) = accept
        if accept && !d.labels(wi) then falsePos += 1
        if !accept && d.labels(wi) then falseNeg += 1

    def errors: Int = falsePos + falseNeg

    /** The balanced error. */
    def score: Double =
      val np = d.positives
      val nn = d.n - np
      if np == 0 then falsePos.toDouble / nn
      else if nn == 0 then falseNeg.toDouble / np
      else 0.5 * (falseNeg.toDouble / np + falsePos.toDouble / nn)

  /** A change of one parameter, with what it touches: 0 a layer-1 head, 1 a feature, 2 the outputs. */
  private final case class Move(level: Int, index: Int, apply: () => Unit, undo: () => Unit)

  private def randomMove(p: Params, rng: Random): Move =
    val c = p.c
    val R = c.range
    def value(old: Int): Int =
      var v = old
      while v == old do v = if rng.nextDouble() < 0.8 then rng.nextInt(3) - 1 else rng.nextInt(2 * R + 1) - R
      v
    def set(a: Array[Int], i: Int, level: Int, index: Int): Move =
      val old = a(i)
      val v = value(old)
      Move(level, index, () => a(i) = v, () => a(i) = old)
    def flip(a: Array[Boolean], i: Int, level: Int, index: Int): Move =
      Move(level, index, () => a(i) = !a(i), () => a(i) = !a(i))
    val t = p.t
    val choice = rng.nextDouble()
    if choice < 0.1 && c.heads1 > 0 then
      val h = rng.nextInt(c.heads1)
      if rng.nextDouble() < 0.3 then
        val old = p.kind1(h)
        val v = (old + 1 + rng.nextInt(2)) % 3
        Move(0, h, () => p.kind1(h) = v, () => p.kind1(h) = old)
      else set(p.a1(h)(rng.nextInt(t)), rng.nextInt(t), 0, h)
    else if choice < 0.4 && c.features > 0 then
      val j = rng.nextInt(c.features)
      val r = rng.nextInt(c.heads1 * t + t + Mods.length + 2)
      if r < c.heads1 * t then set(p.fw(j)(r / t), r % t, 1, j)
      else if r < c.heads1 * t + t then set(p.fu(j), r - c.heads1 * t, 1, j)
      else if r < c.heads1 * t + t + Mods.length then set(p.fm(j), r - c.heads1 * t - t, 1, j)
      else if r == c.heads1 * t + t + Mods.length then set(p.fb, j, 1, j)
      else flip(p.fs, j, 1, j)
    else if choice < 0.5 && c.heads2 > 0 then
      val h = rng.nextInt(c.heads2)
      if rng.nextDouble() < 0.3 then
        val old = p.kind2(h)
        Move(2, h, () => p.kind2(h) = 1 - old, () => p.kind2(h) = old)
      else set(p.a2(h)(rng.nextInt(t)), rng.nextInt(t), 2, h)
    else
      val u = rng.nextInt(c.outputs)
      val r = rng.nextInt(c.heads1 * t + c.heads2 * c.features + c.features + t + Mods.length + 3)
      var r2 = r
      if r2 < c.heads1 * t then return set(p.ow1(u)(r2 / t), r2 % t, 2, u)
      r2 -= c.heads1 * t
      if r2 < c.heads2 * c.features then return set(p.ow2(u)(r2 / c.features), r2 % c.features, 2, u)
      r2 -= c.heads2 * c.features
      if r2 < c.features then return set(p.of(u), r2, 2, u)
      r2 -= c.features
      if r2 < t then return set(p.ou(u), r2, 2, u)
      r2 -= t
      if r2 < Mods.length then return set(p.om(u), r2, 2, u)
      r2 -= Mods.length
      if r2 == 0 then set(p.ob, u, 2, u)
      else if r2 == 1 then flip(p.os, u, 2, u)
      else flip(p.on, u, 2, u)

  private def recompute(e: Eval, m: Move): Unit = m.level match
    case 0 =>
      e.layer1(m.index)
      for j <- 0 until e.p.c.features do e.feature(j)
      e.outputs()
    case 1 =>
      e.feature(m.index)
      e.outputs()
    case _ => e.outputs()

  final case class Result(params: Params, errors: Int, score: Double, restart: Int, iterations: Int)

  /** Simulated annealing with restarts; stops at the first program without errors, then removes every
    * parameter it can remove without an error. */
  def learn(d: Data, c: Config, log: String => Unit = _ => ()): Result =
    val lambda = 3e-4
    var best: Result = null
    var r = 0
    while r < c.restarts && (best == null || best.errors > 0) do
      val rng = Random(c.seed.toLong + 1009L * r)
      val p = Params(c, d.t)
      for h <- 0 until c.heads1 do p.kind1(h) = if h == 0 then 0 else rng.nextInt(3)
      for h <- 0 until c.heads2 do p.kind2(h) = if h == 0 then 0 else rng.nextInt(2)
      p.on(0) = true
      val e = Eval(d, p)
      e.all()
      var cur = e.score + lambda * p.size
      var bestHere = (p.copy, e.errors, cur)
      var it = 0
      val t0 = 0.005
      val t1 = 0.0001
      while it < c.iters && bestHere._2 > 0 do
        val temp = t0 * math.pow(t1 / t0, it.toDouble / c.iters)
        val m = randomMove(p, rng)
        m.apply()
        recompute(e, m)
        val s = e.score + lambda * p.size
        if s <= cur || rng.nextDouble() < math.exp((cur - s) / temp) then
          cur = s
          if s < bestHere._3 then bestHere = (p.copy, e.errors, s)
        else
          m.undo()
          recompute(e, m)
        it += 1
      log(s"restart ${r + 1}: ${bestHere._2} errors after $it iterations")
      if best == null || bestHere._2 < best.errors || (bestHere._2 == best.errors && bestHere._3 < best.score) then
        best = Result(bestHere._1, bestHere._2, bestHere._3, r + 1, it)
      r += 1
    if best.errors == 0 then best.copy(params = simplify(d, best.params)) else best

  /** Zero every parameter (and switch off every unit) that the samples do not need. */
  def simplify(d: Data, p0: Params): Params =
    val p = p0.copy
    val e = Eval(d, p)
    e.all()
    val errors0 = e.errors
    def attempt(level: Int, index: Int)(change: => () => Unit): Unit =
      val undo = change
      recompute(e, Move(level, index, () => (), () => ()))
      if e.errors > errors0 then
        undo()
        recompute(e, Move(level, index, () => (), () => ()))
    def zero(a: Array[Int], i: Int, level: Int, index: Int): Unit =
      if a(i) != 0 then attempt(level, index) { val old = a(i); a(i) = 0; () => a(i) = old }
    val c = p.c
    for u <- 0 until c.outputs if p.on(u) && (0 until c.outputs).count(p.on(_)) > 1 do
      attempt(2, u) { p.on(u) = false; () => p.on(u) = true }
    for u <- 0 until c.outputs if p.on(u) do
      for h <- 0 until c.heads1; cc <- 0 until p.t do zero(p.ow1(u)(h), cc, 2, u)
      for h <- 0 until c.heads2; j <- 0 until c.features do zero(p.ow2(u)(h), j, 2, u)
      for j <- 0 until c.features do zero(p.of(u), j, 2, u)
      for cc <- 0 until p.t do zero(p.ou(u), cc, 2, u)
      for m <- Mods.indices do zero(p.om(u), m, 2, u)
      zero(p.ob, u, 2, u)
    for j <- 0 until c.features do
      for h <- 0 until c.heads1; cc <- 0 until p.t do zero(p.fw(j)(h), cc, 1, j)
      for cc <- 0 until p.t do zero(p.fu(j), cc, 1, j)
      for m <- Mods.indices do zero(p.fm(j), m, 1, j)
      zero(p.fb, j, 1, j)
    for h <- 0 until c.heads1 if p.kind1(h) == 0; q <- 0 until p.t; cc <- 0 until p.t do zero(p.a1(h)(q), cc, 0, h)
    for h <- 0 until c.heads2 if p.kind2(h) == 0; q <- 0 until p.t; cc <- 0 until p.t do zero(p.a2(h)(q), cc, 2, h)
    p

  /** The learned parameters as a D-RASP program. */
  /** The D-RASP program of the parameters, with positions for words up to length `longest` at least. */
  def program(alphabet: List[String], p: Params, longest: Int = 0): Program =
    val c = p.c
    val t = p.t
    val (h1, feats, h2) = p.used
    val ops = scala.collection.mutable.ArrayBuffer.empty[Op]
    val tok = Program.Token
    val pos = Program.Pos
    val shifts = scala.collection.mutable.Map.empty[Int, String]
    def shift(d: Int): String = shifts.getOrElseUpdate(d, {
      val name = if d == 1 then "prev" else s"prev$d"
      ops += Op.Select(name, pos, pos, Logits.Shift(d))
      name
    })
    def matrix(a: Array[Array[Int]]): Vector[Vector[Rat]] = a.toVector.map(_.toVector.map(x => Rat.int(x)))
    def head(name: String, kind: Int, a: Array[Array[Int]], value: String): Unit =
      if kind != 0 then ops += Op.Aggregate(name, List(shift(kind)), value)
      else if a.forall(_.forall(_ == 0)) then ops += Op.Aggregate(name, Nil, value)
      else
        ops += Op.Select(s"s_$name", tok, tok, Logits.Bilinear(Some(matrix(a)), None, Ln2, Digits))
        ops += Op.Aggregate(name, List(s"s_$name"), value)
    for h <- h1.toSeq.sorted do head(s"m$h", p.kind1(h), p.a1(h), tok)
    def mods(w: Array[Int]): List[NExpr] =
      Mods.indices.toList.filter(w(_) != 0).map { m =>
        val (mod, r) = Mods(m)
        NExpr.Scale(Rat.int(w(m)), NExpr.Ind(BExpr.Mod(NExpr.Index(pos), mod, r)))
      }
    def coords(v: String, w: Array[Int]): List[NExpr] =
      w.indices.toList.filter(w(_) != 0).map(i => NExpr.Scale(Rat.int(w(i)), NExpr.Coord(v, i)))
    def threshold(terms: List[NExpr], strict: Boolean): BExpr =
      val sum = NExpr.Sum(terms)
      if strict then BExpr.Not(BExpr.Ge(NExpr.Scale(Rat.int(-1), sum), NExpr.Const(Rat.Zero)))
      else BExpr.Ge(sum, NExpr.Const(Rat.Zero))
    val featureNames = (0 until c.features).map(j => s"f$j")
    for j <- feats.toSeq.sorted do
      val terms = h1.toList.sorted.flatMap(h => coords(s"m$h", p.fw(j)(h))) ++ coords(tok, p.fu(j)) ++
        mods(p.fm(j)) ++ (if p.fb(j) != 0 then List(NExpr.Const(Rat.int(p.fb(j)))) else Nil)
      val inputs = (tok :: h1.toList.sorted.filter(h => p.fw(j)(h).exists(_ != 0)).map(h => s"m$h")) ++
        (if p.fm(j).exists(_ != 0) then List(pos) else Nil)
      ops += Op.ElementWise(featureNames(j), inputs, Output.Numerical(List(Part.Scalar(NExpr.Ind(threshold(terms,
        p.fs(j)))))))
    if h2.nonEmpty then
      // the vector of the features that layer 2 reads (others are 0)
      val parts = (0 until c.features).toList.map(j =>
        if feats.contains(j) then Part.Scalar(NExpr.Coord(featureNames(j), 0)) else Part.Scalar(NExpr.Const(Rat.Zero)))
      ops += Op.ElementWise("f", feats.toList.sorted.map(featureNames), Output.Numerical(parts))
      for h <- h2.toSeq.sorted do head(s"n$h", p.kind2(h), p.a2(h), "f")
    val units = (0 until c.outputs).toList.filter(p.on(_))
    val conds = units.map { u =>
      val terms = h1.toList.sorted.flatMap(h => coords(s"m$h", p.ow1(u)(h))) ++
        h2.toList.sorted.flatMap(h => coords(s"n$h", p.ow2(u)(h))) ++
        feats.toList.sorted.filter(p.of(u)(_) != 0).map(j => NExpr.Scale(Rat.int(p.of(u)(j)), NExpr.Coord(featureNames(j), 0))) ++
        coords(tok, p.ou(u)) ++ mods(p.om(u)) ++ (if p.ob(u) != 0 then List(NExpr.Const(Rat.int(p.ob(u)))) else Nil)
      threshold(terms, p.os(u))
    }
    val inputs = (List(tok) ++ h1.toList.sorted.map(h => s"m$h") ++ h2.toList.sorted.map(h => s"n$h") ++
      feats.toList.sorted.map(featureNames) ++ (if units.exists(u => p.om(u).exists(_ != 0)) then List(pos) else Nil))
      .distinct
    val body = if conds.isEmpty then BExpr.Const(true) else if conds.length == 1 then conds.head else BExpr.And(conds)
    ops += Op.ElementWise("Out", inputs, Output.Numerical(List(Part.Scalar(NExpr.Ind(body)))))
    Program.prune(Program(alphabet, math.max(c.positions, longest + 1), ops.toList, "Out", "D-RASP learner"))
