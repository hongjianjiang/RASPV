package raspv.variants

import java.util.{Arrays, IdentityHashMap}
import scala.collection.mutable
import raspv.crasp.*

/** Compares two causal programs on every word of at most n letters, without a solver.
  *
  * A machine reads a word letter by letter. Its state holds what later positions can still
  * see of the word: one component per attention, sum or shift. Words of the same length
  * that lead both programs into the same states are merged, since all their extensions get
  * the same answers. States are visited in the order of their least words, so the first
  * violation is the shortest and, among those, alphabetically first counterexample.
  *
  * Programs run by their own semantics (Core.scala, crasp/Evaluator.scala), so the result
  * does not depend on the translation into C-RASP. */
object Search:
  final case class Result(
      /** A violating word: the shortest one if `shortest`. */
      counterexample: Option[List[String]],
      shortest: Boolean,
      /** All words up to this length have been read. */
      complete: Int,
      /** Violating words and all words by length, from 1; None if not counted or too many words to count. */
      counts: Option[Vector[(Long, Long)]],
      /** The merged states that were stored. */
      states: Long)

  /** Component values are ids that are valid for one length and one machine only. */
  trait Machine:
    /** The number of components. */
    def width: Int
    /** Writes the state of the empty word to out(at), out(at + 1), ... */
    def start(out: Array[Int], at: Int): Unit
    /** The next steps read letter number `length` (from 1). */
    def level(length: Int): Unit
    /** Reads a letter in the state at in(at), ...; writes the next state unless out is null; does it accept the word? */
    def step(in: Array[Int], at: Int, letter: Int, out: Array[Int], to: Int): Boolean

  /** The space for the merged states of one length, in ints. */
  private val MaxStored = 1L << 28

  /** violates(first program accepts, second program accepts). Merges the words of each length while their states
    * fit in `stored` ints; then `threads` threads read the remaining letters depth-first, without merging. */
  def run(makeA: () => Machine, makeB: () => Machine, letters: Vector[String], n: Int,
      violates: (Boolean, Boolean) => Boolean, countAll: Boolean, seconds: Double, stored: Long = MaxStored,
      threads: Int = (Runtime.getRuntime.availableProcessors / 2) max 1): Result =
    val deadline = System.nanoTime() + (seconds * 1e9).toLong
    def late = System.nanoTime() > deadline
    val (a, b) = (makeA(), makeB())
    val w = a.width + b.width
    val k = letters.length
    val exact = (1 to n).map(BigInt(k).pow(_)).sum.isValidLong
    // Per length: the entry that each state was first reached from, and the letter.
    val parents = mutable.ArrayBuffer.empty[Array[Int]]
    val bad = new Array[Long](n + 1)
    var level = Level(w)
    a.start(level.scratch, 0)
    b.start(level.scratch, a.width)
    level.add(1L, 0)
    var states = 1L
    var first = Option.empty[Vector[Int]]

    /** The least word of a stored state. */
    def word(length: Int, entry: Int): Vector[Int] =
      var out = List.empty[Int]
      var (l, e) = (length, entry)
      while l > 0 do
        val p = parents(l - 1)(e)
        out = p % k :: out
        e = p / k
        l -= 1
      out.toVector

    def result(complete: Int, shortest: Boolean = true) = Result(first.map(_.map(letters).toList), shortest, complete,
      if exact && countAll && complete == n then Some((1 to n).map(l => (bad(l), BigInt(k).pow(l).toLong)).toVector) else None, states)

    var length = 1
    while length <= n && (length == n || level.size.toLong * k * w <= stored) do
      a.level(length)
      b.level(length)
      val last = length == n
      val next = Level(w)
      val out = if last then null else next.scratch
      var e = 0
      while e < level.size do
        if (e & 1023) == 0 && late then return result(length - 1)
        val (block, at) = (level.block(e), level.offset(e))
        var c = 0
        while c < k do
          val x = a.step(block, at, c, out, 0)
          val y = b.step(block, at + a.width, c, out, a.width)
          if violates(x, y) then
            if first.isEmpty then first = Some(word(length - 1, e) :+ c)
            if !countAll then return result(length - 1)
            if exact then bad(length) += level.count(e)
          if !last then next.add(if exact then level.count(e) else 0L, Math.addExact(Math.multiplyExact(e, k), c))
          c += 1
        e += 1
      if !last then
        parents += next.parentArray
        level = next
        states += next.size
      length += 1
    if length > n then return result(n)

    // Depth-first from the stored states of length `from`; they are in the order of their least words.
    val from = length - 1
    val chunk = 256
    val nextChunk = java.util.concurrent.atomic.AtomicInteger(0)
    // Without counting, words longer than a known counterexample need not be read.
    val limit = java.util.concurrent.atomic.AtomicInteger(n)
    val stop = java.util.concurrent.atomic.AtomicBoolean(false)
    val top = level
    def tail(): (Array[Long], Option[(Int, Int, Vector[Int])]) =
      val (a, b) = (makeA(), makeB())
      val path = new Array[Int](n)
      val at = Array.fill(n)(new Array[Int](w)) // the state after so many letters
      val bad = new Array[Long](n + 1)
      var best = Option.empty[(Int, Int, Vector[Int])]
      a.start(at(0), 0)
      b.start(at(0), a.width)
      var known = 0 // at(0) .. at(known) are the states along path

      def down(done: Int, entry: Int, words: Long): Unit =
        var c = 0
        while c < k && done < limit.get do
          path(done) = c
          a.level(done + 1)
          b.level(done + 1)
          val out = if done + 1 == n then null else at(done + 1)
          val x = a.step(at(done), 0, c, out, 0)
          val y = b.step(at(done), a.width, c, out, a.width)
          if violates(x, y) then
            if exact then bad(done + 1) += words
            // Entries and paths come in alphabetical order, so only a shorter word is better.
            if best.forall(_._1 > done + 1) then best = Some((done + 1, entry, path.take(done + 1).toVector))
            if !countAll then limit.accumulateAndGet(done + 1, _ min _)
          if done + 1 < n then down(done + 1, entry, words)
          c += 1

      var i = nextChunk.getAndIncrement()
      while i.toLong * chunk < top.size && !stop.get do
        for e <- i * chunk until ((i + 1) * chunk min top.size) if !stop.get do
          if late then stop.set(true)
          else
            val target = word(from, e)
            var d = 0
            while d < known && path(d) == target(d) do d += 1
            while d < from do
              path(d) = target(d)
              a.level(d + 1)
              b.level(d + 1)
              a.step(at(d), 0, target(d), at(d + 1), 0)
              b.step(at(d), a.width, target(d), at(d + 1), a.width)
              d += 1
            known = from
            down(from, e, if exact then top.count(e) else 0L)
        i = nextChunk.getAndIncrement()
      (bad, best)

    val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
    val parts =
      try
        val futures = List.fill(threads)(pool.submit(() =>
          try tail() catch case e: Throwable => { stop.set(true); throw e }))
        try futures.map(_.get) catch case e: java.util.concurrent.ExecutionException => throw e.getCause
      finally pool.shutdownNow()
    for (xs, _) <- parts; l <- 1 to n do bad(l) += xs(l)
    val shortest = first.isDefined || !stop.get
    if first.isEmpty then first = parts.flatMap(_._2).minByOption((l, e, _) => (l, e)).map(_._3)
    val complete = if stop.get then from else if first.isDefined && !countAll then first.get.length - 1 else n
    result(complete, shortest)

  /** The merged states of one length, in the order of discovery: a hash table over blocks of ints. */
  private final class Level(w: Int):
    private val Block = 1 << 12
    val scratch = new Array[Int](w)
    var size = 0
    private val blocks = mutable.ArrayBuffer.empty[Array[Int]]
    private var counts = new Array[Long](64)
    private var parents = new Array[Int](64)
    private var hashes = new Array[Int](64)
    private var table = Array.fill(128)(-1)

    def block(e: Int): Array[Int] = blocks(e >> 12)
    def offset(e: Int): Int = (e & (Block - 1)) * w
    def count(e: Int): Long = counts(e)
    def parentArray: Array[Int] = Arrays.copyOf(parents, size)

    /** Adds the state in scratch, or its words to an equal state. */
    def add(words: Long, parent: Int): Unit =
      val h0 = Arrays.hashCode(scratch) * 0x9E3779B9
      val h = h0 ^ (h0 >>> 15)
      var i = h & (table.length - 1)
      var e = table(i)
      while e >= 0 && !(hashes(e) == h && Arrays.equals(block(e), offset(e), offset(e) + w, scratch, 0, w)) do
        i = (i + 1) & (table.length - 1)
        e = table(i)
      if e >= 0 then counts(e) += words
      else
        if size == counts.length then
          counts = Arrays.copyOf(counts, size * 2)
          parents = Arrays.copyOf(parents, size * 2)
          hashes = Arrays.copyOf(hashes, size * 2)
        if (size & (Block - 1)) == 0 then blocks += new Array[Int](Block * w)
        System.arraycopy(scratch, 0, block(size), offset(size), w)
        counts(size) = words
        parents(size) = parent
        hashes(size) = h
        table(i) = size
        size += 1
        if size * 2 > table.length then
          table = Array.fill(table.length * 2)(-1)
          for x <- 0 until size do
            var j = hashes(x) & (table.length - 1)
            while table(j) >= 0 do j = (j + 1) & (table.length - 1)
            table(j) = x

  // -- components ----------------------------------------------------------------------------

  private final class Key(val a: Array[Int]):
    private val h = Arrays.hashCode(a)
    override def hashCode = h
    override def equals(o: Any) = o match
      case k: Key => h == k.h && Arrays.equals(a, k.a)
      case _      => false

  /** Numbers the states of one component, separately for each length; length 0 has the state 0 only. */
  private final class Component(initial: Array[Int], n: Int):
    private final class Table:
      val states = mutable.ArrayBuffer.empty[Array[Int]]
      val ids = mutable.HashMap.empty[Key, Int]
      /** (state at the length before, input) -> state */
      val memo = mutable.LongMap.empty[Int]
    private val tables = Array.fill(n + 1)(Table())
    private var length = 0
    tables(0).states += initial

    def level(l: Int): Unit = length = l
    /** The state before the letter that is being read. */
    def state(id: Int): Array[Int] = tables(length - 1).states(id)
    def move(id: Int, input: Int, f: Array[Int] => Array[Int]): Int =
      val t = tables(length)
      t.memo.getOrElseUpdate(id.toLong << 32 | input, {
        val x = f(state(id))
        t.ids.getOrElseUpdate(Key(x), { t.states += x; t.states.length - 1 })
      })

  /** Numbers pairs of numbers. */
  private final class Pairs:
    private val ids = mutable.LongMap.empty[Int]
    def apply(a: Int, b: Int): Int = ids.getOrElseUpdate(a.toLong << 32 | b, ids.size)

  private def small(x: Long): Int =
    if x.toInt == x then x.toInt else throw VariantError("a sum that does not fit in 32 bits")

  // -- programs of the common core -------------------------------------------------------------

  /** Runs p on words of at most n letters, by the semantics of Interpreter. */
  final class CoreMachine(p: Program, letters: Vector[String], n: Int) extends Machine:
    import Vec.*
    private val bos = p.bos.isDefined
    /** The last position of a word of n letters. */
    private val end = if bos then n else n - 1

    // Values by number.
    private val values = mutable.ArrayBuffer.empty[Value]
    private val valueId = mutable.HashMap.empty[Value, Int]
    private val longId = mutable.LongMap.empty[Int]
    private def id(v: Value): Int = v match
      case x: Long => idOf(x)
      case _       => valueId.getOrElseUpdate(v, { values += v; values.length - 1 })
    private def idOf(x: Long): Int = longId.getOrElseUpdate(x, { values += x; values.length - 1 })

    private var pos = 0
    private var stamp = 0
    private var token = 0
    private var state: Array[Int] = new Array[Int](0)
    private var base = 0

    /** A vector at the current position, as a value number or as a number. */
    private abstract class Node:
      private var idStamp, numStamp = -1
      private var idValue = 0
      private var numValue = 0L
      final def id: Int = { if idStamp != stamp then { idValue = computeId; idStamp = stamp }; idValue }
      final def num: Long = { if numStamp != stamp then { numValue = computeNum; numStamp = stamp }; numValue }
      protected def computeId: Int = idOf(num)
      protected def computeNum: Long = Values.num(values(id))

    /** A vector that remembers something about the earlier positions. */
    private abstract class Memory(initial: Array[Int]) extends Node:
      val slot = memories.length
      memories += this
      val component = Component(initial, end + 1)
      final def current: Array[Int] = component.state(state(base + slot))
      /** What the next state depends on besides this state. */
      def input: Int
      def next(s: Array[Int]): Array[Int]

    private val memories = mutable.ArrayBuffer.empty[Memory]
    private val nodes = IdentityHashMap[Vec, Node]()
    private def node(v: Vec): Node =
      val known = nodes.get(v)
      if known != null then known else { val x = compile(v); nodes.put(v, x); x }

    // The possible values of queries.
    private val MaxValues = 5000
    private val MaxTuples = 400000
    private enum Dom:
      case Set(xs: scala.collection.immutable.Set[Value])
      case Range(lo: Long, hi: Long)
      def range: (Long, Long) = this match
        case Set(xs)       => val ys = xs.map(Values.num); (ys.min, ys.max)
        case Range(lo, hi) => (lo, hi)
      def set: scala.collection.immutable.Set[Value] = this match
        case Set(xs) => xs
        case Range(lo, hi) =>
          if BigInt(hi) - lo >= MaxValues then throw VariantError(s"a number with more than $MaxValues values is used as a symbol")
          (lo to hi).map(x => x: Value).toSet
    private def hull(a: (Long, Long), b: (Long, Long)) = Dom.Range(a._1 min b._1, a._2 max b._2)
    private val doms = IdentityHashMap[Vec, Dom]()
    private def dom(v: Vec): Dom =
      val known = doms.get(v)
      if known != null then known
      else
        val d: Dom = v match
          case _: Token  => Dom.Set((p.alphabet.map(_._1) ++ p.bos).toSet)
          case _: Pos    => Dom.Range(0, end)
          case m: PosMod => Dom.Range(0, m.m - 1)
          case _: Compare => Dom.Set(Set(0L, 1L))
          case m: MapV   =>
            val args = m.args.map(a => dom(a).set.toList)
            if args.map(a => BigInt(a.length)).product > MaxTuples then throw VariantError(s"a table with more than $MaxTuples entries")
            Dom.Set(args.foldRight(Iterator(List.empty[Value]).toList)((xs, rest) => xs.flatMap(x => rest.map(x :: _))).map(m.f).toSet)
          case l: Linear =>
            val (lo, hi) = l.terms.foldLeft((l.const, l.const)) { case ((lo, hi), (c, x)) =>
              val (a, b) = dom(x).range
              (Math.addExact(lo, Math.multiplyExact(c, if c >= 0 then a else b)),
                Math.addExact(hi, Math.multiplyExact(c, if c >= 0 then b else a)))
            }
            Dom.Range(lo, hi)
          case c: IfV     => hull(dom(c.yes).range, dom(c.no).range)
          case s: Sum     =>
            val (lo, hi) = dom(s.value).range
            Dom.Range(Math.multiplyExact(lo min 0, end + 1L), Math.multiplyExact(hi max 0, end + 1L))
          case a: Attend  => Dom.Set(dom(a.value).set ++ a.default)
          case s: Shift   => Dom.Set(dom(s.value).set + s.default)
          case r: Reduced => hull(dom(r.value).range, (r.default, r.default))
        doms.put(v, d)
        d

    /** Does the vector only depend on the position? */
    private def fixed(v: Vec): Boolean = v match
      case _: Pos | _: PosMod => true
      case m: MapV    => m.args.forall(fixed)
      case l: Linear  => l.terms.forall((_, x) => fixed(x))
      case c: IfV     => fixed(c.cond) && fixed(c.yes) && fixed(c.no)
      case c: Compare => fixed(c.e)
      case _          => false

    /** The queries of an attention: their numbers, the matches of a key, and the last position that asks each. */
    private final class Queries(key: Vec, query: Vec, pred: Pred):
      private val all: Array[Value] = dom(query).set.toArray
      val size: Int = all.length
      private val index = mutable.LongMap.from(all.indices.iterator.map(i => id(all(i)).toLong -> i))
      private val lastAsked: Array[Int] =
        if !fixed(query) then Array.fill(size)(end)
        else
          val run = Interpreter(p).run(Seq.fill(n)(p.letters.head))
          val at = (0 to end).map(run.at(query, _))
          all.map(at.lastIndexOf(_))
      private val rows = mutable.LongMap.empty[Array[Boolean]]
      val (k, q) = (node(key), node(query))
      def asked: Int = index.getOrElse(q.id, throw IllegalStateException(s"a query outside its range: ${values(q.id)}"))
      /** Which queries does the key at the current position match? */
      def matches: Array[Boolean] = rows.getOrElseUpdate(k.id, { val x = values(k.id); all.map(pred(_, x)) })
      /** Can a later position ask query i? */
      def alive(i: Int): Boolean = lastAsked(i) > pos

    private def compile(v: Vec): Node = v match
      case _: Token  => new Node { override def computeId = token }
      case _: Pos    => new Node { override def computeNum = pos.toLong }
      case m: PosMod => new Node { override def computeNum = (pos % m.m).toLong }
      case m: MapV   =>
        val args = m.args.map(node).toArray
        val pairs = Array.fill(args.length)(Pairs())
        val table = mutable.LongMap.empty[Int]
        new Node:
          override def computeId =
            var t = 0
            var i = 0
            while i < args.length do { t = pairs(i)(t, args(i).id); i += 1 }
            table.getOrElseUpdate(t, CoreMachine.this.id(m.f(args.toList.map(a => values(a.id)))))
      case l: Linear =>
        val (cs, xs) = (l.terms.map(_._1).toArray, l.terms.map(t => node(t._2)).toArray)
        new Node:
          override def computeNum =
            var s = l.const
            var i = 0
            while i < cs.length do { s = Math.addExact(s, Math.multiplyExact(cs(i), xs(i).num)); i += 1 }
            s
      case c: IfV =>
        val (x, y, z) = (node(c.cond), node(c.yes), node(c.no))
        new Node { override def computeNum = if x.num != 0 then y.num else z.num }
      case c: Compare =>
        val x = node(c.e)
        new Node { override def computeNum = if (if c.equal then x.num == 0 else x.num <= 0) then 1L else 0L }
      case s: Shift =>
        val x = node(s.value)
        val default = id(s.default)
        if s.by == 0 then x
        else new Memory(Array.fill(s.by)(default)):
          // current(k) is the value k + 1 positions back.
          override def computeId = current(s.by - 1)
          def input = x.id
          def next(o: Array[Int]) = Array.tabulate(s.by) { k =>
            // Read by the position that is s.by after it, if there is one.
            if pos - k + s.by > end then default else if k == 0 then x.id else o(k - 1) }
      case a: Attend if a.pick == Pick.Closest => closest(a)
      case a: Attend =>
        val qs = Queries(a.key, a.query, a.pred)
        val x = node(a.value)
        val pairs = Pairs()
        val first = a.pick == Pick.First
        new Memory(Array.fill(qs.size)(-1)):
          override def computeId =
            val i = qs.asked
            val seen = current(i)
            val here = !a.strict && qs.matches(i)
            if here && (!first || seen < 0) then x.id
            else if seen >= 0 then seen
            else CoreMachine.this.id(a.default.get)
          def input = pairs(qs.k.id, x.id)
          def next(o: Array[Int]) =
            val m = qs.matches
            Array.tabulate(qs.size)(i => if !qs.alive(i) then -1 else if m(i) && (!first || o(i) < 0) then x.id else o(i))
      case s: Sum =>
        val qs = Queries(s.key, s.query, s.pred)
        val x = node(s.value)
        val pairs = Pairs()
        new Memory(new Array[Int](qs.size)):
          override def computeNum = { val i = qs.asked; current(i) + (if qs.matches(i) then x.num else 0L) }
          def input = pairs(qs.k.id, x.id)
          def next(o: Array[Int]) =
            val m = qs.matches
            Array.tabulate(qs.size)(i => if !qs.alive(i) then 0 else if m(i) then small(o(i) + x.num) else o(i))
      case r: Reduced =>
        val qs = Queries(r.key, r.query, r.pred)
        val x = node(r.value)
        val pairs = Pairs()
        // Per query: the number of matches (at most 1 for min and max), and their least, largest or summed value.
        new Memory(new Array[Int](2 * qs.size)):
          private def join(count: Int, old: Int): Long =
            if count == 0 then x.num else r.op match
              case Reduce.Min  => x.num min old
              case Reduce.Max  => x.num max old
              case Reduce.Mean => x.num + old
          override def computeNum =
            val i = qs.asked
            val (c, o) = (current(2 * i), current(2 * i + 1))
            val here = qs.matches(i)
            val total = if here then join(c, o) else o.toLong
            if c == 0 && !here then r.default
            else if r.op == Reduce.Mean then total / (c + (if here then 1 else 0))
            else total
          def input = pairs(qs.k.id, x.id)
          def next(o: Array[Int]) =
            val m = qs.matches
            val out = new Array[Int](o.length)
            for i <- 0 until qs.size if qs.alive(i) do
              val c = o(2 * i)
              out(2 * i) = if !m(i) then c else if r.op == Reduce.Mean then c + 1 else 1
              out(2 * i + 1) = if m(i) then small(join(c, o(2 * i + 1))) else o(2 * i + 1)
            out

    /** A match at this position has the number of matches as its distance and loses ties. */
    private def closest(a: Attend): Node =
      val qs = Queries(a.key, a.query, a.pred)
      val x = node(a.value)
      val pairs = Pairs()
      // The value at position 0, then per query: the number of matches, the last one, and its value.
      // The number is -1 once no match can be nearer to itself than the match before it.
      new Memory(new Array[Int](1 + 3 * qs.size)):
        override def computeId =
          val i = qs.asked
          val s = current
          val c = s(1 + 3 * i)
          if qs.matches(i) && (c == 0 || c > 0 && c + 1 < pos - s(2 + 3 * i)) then x.id
          else if c != 0 then s(3 + 3 * i)
          else if pos == 0 then x.id
          else s(0)
        def input = pairs(qs.k.id, x.id)
        def next(o: Array[Int]) =
          val m = qs.matches
          val out = new Array[Int](o.length)
          out(0) = if pos == 0 then x.id else o(0)
          for i <- 0 until qs.size if qs.alive(i) do
            val j = 1 + 3 * i
            val (c, last) = if m(i) then (if o(j) < 0 then -1 else o(j) + 1, pos) else (o(j), o(j + 1))
            // Later, c only grows and the distance to the last match stays below end - last.
            val never = c < 0 || c > 0 && c + 1 >= end - last
            out(j) = if never then -1 else c
            out(j + 1) = if never then 0 else last
            out(j + 2) = if m(i) then x.id else o(j + 2)
          out

    private val accept = node(p.accept)
    val width: Int = memories.length
    private val symbols = letters.map(l => id(p.alphabet.find(_._2 == l).get._1)).toArray
    private val all = memories.toArray

    private def advance(out: Array[Int], to: Int): Unit =
      var i = 0
      while i < all.length do
        val m = all(i)
        out(to + i) = m.component.move(state(base + i), m.input, m.next)
        i += 1

    def start(out: Array[Int], at: Int): Unit =
      state = new Array[Int](width)
      base = 0
      p.bos match
        case None    => Arrays.fill(out, at, at + width, 0)
        case Some(b) =>
          moveTo(0)
          token = id(b)
          stamp += 1
          advance(out, at)

    private def moveTo(position: Int): Unit =
      pos = position
      all.foreach(_.component.level(position + 1))

    def level(length: Int): Unit = moveTo(if bos then length else length - 1)

    def step(in: Array[Int], at: Int, letter: Int, out: Array[Int], to: Int): Boolean =
      state = in
      base = at
      token = symbols(letter)
      stamp += 1
      if out != null then advance(out, to)
      accept.num != 0

  // -- C-RASP programs ---------------------------------------------------------------------------

  /** Runs a C-RASP program by the semantics of crasp.Evaluator. */
  final class CraspMachine(c: CRASP, output: String, letters: Vector[String], n: Int) extends Machine:
    private val boolBodies = c.boolRules.map(r => r.name.toLowerCase -> r.body).toMap
    private val countBodies = c.countRules.map(r => r.name.toLowerCase -> r.body).toMap
    private var pos = 0
    private var stamp = 0
    private var letter = ""
    private var state: Array[Int] = new Array[Int](0)
    private var base = 0

    private final class Rule[A](name: String, body: => () => A):
      private lazy val f = body
      private var (seen, busy) = (-1, -1)
      private var value: A = scala.compiletime.uninitialized
      def apply(): A =
        if seen != stamp then
          if busy == stamp then throw VariantError(s"the rule $name depends on itself at the same position")
          busy = stamp
          value = f()
          seen = stamp
        value

    private final class Counter(val atom: CountAtomCounting):
      val slot = counters.length
      counters += this
      private val offsets = Ast.offsets(atom).map(_.toArray)
      private val depth = offsets.fold(1)(_.maxOption.getOrElse(0))
      val component = Component(new Array[Int](depth), n)
      lazy val body: () => Boolean = bool(atom.boolExpr)
      def value: Long =
        val s = component.state(state(base + slot))
        offsets match
          case None     => s(0) + (if body() then 1L else 0L)
          case Some(ks) => ks.count(k => if k == 0 then body() else s(k - 1) == 1).toLong
      def next(s: Array[Int]): Array[Int] =
        val b = if body() then 1 else 0
        if offsets.isEmpty then Array(s(0) + b)
        // s(k) is the value k + 1 positions back; later positions of the word are at most n - 1.
        else Array.tabulate(depth)(k => if k == 0 then b else s(k - 1))

    private val counters = mutable.ArrayBuffer.empty[Counter]
    private val counterOf = mutable.HashMap.empty[CountAtomCounting, Counter]
    private val boolRules = mutable.HashMap.empty[String, Rule[Boolean]]
    private val countRules = mutable.HashMap.empty[String, Rule[Long]]
    private val pending = mutable.Queue.empty[() => Unit]

    private def boolRule(name: String): Rule[Boolean] = boolRules.getOrElseUpdate(name.toLowerCase, {
      val body = boolBodies.getOrElse(name.toLowerCase, throw VariantError(s"no Boolean rule $name"))
      lazy val f = bool(body)
      pending += (() => f)
      Rule(name, f)
    })
    private def countRule(name: String): Rule[Long] = countRules.getOrElseUpdate(name.toLowerCase, {
      val body = countBodies.getOrElse(name.toLowerCase, throw VariantError(s"no count rule $name"))
      lazy val f = count(body)
      pending += (() => f)
      Rule(name, f)
    })

    private def bool(e: BoolExpr): () => Boolean = e match
      case BoolExprAnd(l, r)  => val (a, b) = (bool(l), bool(r)); () => a() && b()
      case BoolExprOr(l, r)   => val (a, b) = (bool(l), bool(r)); () => a() || b()
      case BoolExprNot(x)     => val a = bool(x); () => !a()
      case BoolAtomInitial(x) => () => letter == x
      case BoolAtomPositionPeriod(m, o) => () => m > 0 && Math.floorMod(pos, m) == o
      case BoolAtomBoolRule(r) => val a = boolRule(r); () => a()
      case BoolAtomComparison(strict, l, r) =>
        val (a, b) = (count(l), count(r))
        if strict then () => a() < b() else () => a() <= b()
      case BoolAtomEqual(l, r) => val (a, b) = (count(l), count(r)); () => a() == b()

    private def count(e: CountExpr): () => Long = e match
      case x: CountAtomConst      => val v = x.value.trim.toLong; () => v
      case CountAtomCountRule(r)  => val a = countRule(r); () => a()
      case x: CountAtomCounting   =>
        val k = counterOf.getOrElseUpdate(x, { val k = Counter(x); pending += (() => k.body); k })
        () => k.value
      case CountExprConditional(b, t, f) => val (x, y, z) = (boolRule(b), count(t), count(f)); () => if x() then y() else z()
      case CountExprAdd(l, r)      => val (a, b) = (count(l), count(r)); () => a() + b()
      case CountExprSubtract(l, r) => val (a, b) = (count(l), count(r)); () => a() - b()
      case CountExprMin(l, r)      => val (a, b) = (count(l), count(r)); () => math.min(a(), b())
      case CountExprMax(l, r)      => val (a, b) = (count(l), count(r)); () => math.max(a(), b())

    private val accept = boolRule(output)
    // Compile everything the output reads, so that the number of counters is known.
    while pending.nonEmpty do pending.dequeue()()
    private val all = counters.toArray
    val width: Int = all.length

    def start(out: Array[Int], at: Int): Unit = Arrays.fill(out, at, at + width, 0)
    def level(length: Int): Unit =
      all.foreach(_.component.level(length))
      pos = length - 1
    def step(in: Array[Int], at: Int, l: Int, out: Array[Int], to: Int): Boolean =
      state = in
      base = at
      letter = letters(l)
      stamp += 1
      val answer = accept()
      var i = 0
      while out != null && i < all.length do
        val k = all(i)
        out(to + i) = k.component.move(in(at + i), if k.body() then 1 else 0, k.next)
        i += 1
      answer
