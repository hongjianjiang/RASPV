package raspv.variants

import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}

/** A program with an output at every position of its word. `run` need not be thread-safe. `letters` are the C-RASP
  * letters of the symbols, in the same order. */
final class Transducer(val symbols: List[String], val maxLength: Option[Int], val run: IndexedSeq[String] => Vector[String],
    val letters: List[String]):
  def this(symbols: List[String], maxLength: Option[Int], run: IndexedSeq[String] => Vector[String]) =
    this(symbols, maxLength, run, symbols)
  /** The same program on words of letters. */
  def onLetters: Transducer =
    val symbol = letters.zip(symbols).toMap
    Transducer(letters, maxLength, w => run(w.map(symbol)), letters)

object Transducer:
  /** The output of a causal program at the positions of the word, without BOS. */
  def causal(p: Program): Transducer =
    val it = Interpreter(p)
    val from = if p.bos.isDefined then 1 else 0
    Transducer(p.letters.sorted, p.maxLength, { w =>
      val r = it.run(w)
      w.indices.map(i => r.at(p.accept, i + from).toString).toVector })

/** Compares the outputs of two programs at every position of every word of min to max letters, by running both. */
object Sequences:
  /** Wrong words, all words, and wrong outputs by position (from 1), for one length. */
  final case class Count(length: Int, wrong: Long, words: Long, positions: Vector[Long])
  final case class Result(
      /** The first wrong word in the order of length and then of the symbols. */
      counterexample: Option[Vector[String]],
      /** No shorter word and none before it is wrong. */
      shortest: Boolean,
      /** The lengths whose words have all been read. */
      counts: Vector[Count],
      complete: Boolean)

  def word(symbols: Vector[String], length: Int, number: Long): Vector[String] =
    val out = new Array[String](length)
    var x = number
    for i <- length - 1 to 0 by -1 do
      out(i) = symbols((x % symbols.length).toInt)
      x /= symbols.length
    out.toVector

  def compare(makeA: () => Transducer, makeB: () => Transducer, symbols: Vector[String], min: Int, max: Int, countAll: Boolean,
      seconds: Double, threads: Int = Runtime.getRuntime.availableProcessors): Result =
    val deadline = System.nanoTime() + (seconds * 1e9).toLong
    val chunk = 256L
    val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
    try
      val workers = Vector.fill(threads)((makeA(), makeB()))
      var counts = Vector.empty[Count]
      var first = Option.empty[Vector[String]]
      var shortest = true
      var (late, length) = (false, min)
      while length <= max && !late && (countAll || first.isEmpty) do
        val total = BigInt(symbols.length).pow(length)
        if !total.isValidLong || total > Long.MaxValue / 2 then throw VariantError(s"too many words of $length letters")
        val next = AtomicLong(0)
        val least = AtomicLong(Long.MaxValue)
        val stop = AtomicBoolean(false)
        def work(a: Transducer, b: Transducer): (Long, Array[Long]) =
          var wrong = 0L
          val positions = new Array[Long](length)
          var i = next.getAndAdd(chunk)
          // Without counting, only words before a known counterexample matter.
          while i < total.toLong && !stop.get && (countAll || i < least.get) do
            if System.nanoTime() > deadline then stop.set(true)
            else
              for x <- i until ((i + chunk) min total.toLong) do
                val w = word(symbols, length, x)
                val (u, v) = (a.run(w), b.run(w))
                if u != v then
                  wrong += 1
                  least.accumulateAndGet(x, _ min _)
                  for p <- 0 until length if u(p) != v(p) do positions(p) += 1
              i = next.getAndAdd(chunk)
          (wrong, positions)
        val futures = workers.map((a, b) => pool.submit(() => try work(a, b) catch case e: Throwable => { stop.set(true); throw e }))
        val parts = try futures.map(_.get) catch case e: java.util.concurrent.ExecutionException => throw e.getCause
        late = stop.get
        if first.isEmpty && least.get < Long.MaxValue then
          first = Some(word(symbols, length, least.get))
          shortest = !late
        if !late && (countAll || first.isEmpty) then
          counts :+= Count(length, parts.map(_._1).sum, total.toLong, Vector.tabulate(length)(p => parts.map(_._2(p)).sum))
        length += 1
      Result(first, shortest, counts, !late && counts.length == max - min + 1)
    finally pool.shutdownNow()
