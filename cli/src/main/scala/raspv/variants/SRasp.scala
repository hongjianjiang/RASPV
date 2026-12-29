package raspv.variants

import scala.collection.mutable

/** S-RASP (Strobl et al., Transformers as Transducers, TACL 2025), as programs
  * that accept or reject a word, in the .brasp text syntax with
  *
  *   n = psum(E)      the sum of the number E over the positions 0..i
  *   pos              the position, from 0 (BOS)
  *   + - and < <= = != >= > on numbers, c ? e : f, and pos % m
  *
  * Numbers are natural: a - b is 0 when a < b. Attention sees the positions
  * j < i, as in RASPV's B-RASP; S-RASP's unmasked and future attention is not
  * supported. pos@j = pos@i - c in a score is attention to the c-th position back.
  * S-RASP caps numbers at the length of its padded vectors; here there is no cap. */
object SRasp:
  private enum E:
    case Num(n: Long)
    case Ref(name: String, j: Boolean)
    case Not(x: E)
    case Bin(op: String, l: E, r: E)
    case If(c: E, y: E, n: E)

  private val Tokens = """\s*(?:(\d+)|([A-Za-z_][A-Za-z0-9_]*)(@[ij])?|(<=|>=|!=|[-|&!()<>=+%?:,]))""".r

  def parse(source: String, maxLength: Option[Int] = None): Program =
    var alphabet = List.empty[String]
    var output = Option.empty[String]
    val defined = mutable.LinkedHashMap.empty[String, Vec]
    val token = Vec.Token()
    val pos = Vec.Pos()
    var last = ""

    def fail(m: String) = throw VariantError(m)
    def ref(n: String): Vec = if n == "pos" then pos else defined.getOrElse(n, fail(s"unknown or later name '$n'"))
    def truth(v: Vec): Vec = v match
      case c: Vec.Compare => c
      case _              => Vec.Compare(Vec.Compare(v, true), true)
    def map2(l: Vec, r: Vec)(f: (Boolean, Boolean) => Boolean): Vec =
      Vec.MapV(List(truth(l), truth(r)), xs => if f(xs(0) != 0L, xs(1) != 0L) then 1L else 0L)

    /** The value of e at one position. */
    def build(e: E): Vec = e match
      case E.Num(n)          => Vec.const(n)
      case E.Ref(n, _)       => ref(n)
      case E.Not(x)          => Vec.Compare(build(x), true)
      case E.If(c, y, n)     => Vec.IfV(truth(build(c)), build(y), build(n))
      case E.Bin("%", E.Ref("pos", _), E.Num(m)) if m > 0 => Vec.PosMod(m.toInt)
      case E.Bin("%", _, _)  => fail("% needs pos on the left and a positive constant on the right")
      case E.Bin(op, l, r)   =>
        val (a, b) = (build(l), build(r))
        def diff(x: Vec, y: Vec, c: Long = 0) = Vec.Linear(List(1L -> x, -1L -> y), c)
        op match
          case "|"  => map2(a, b)(_ || _)
          case "&"  => map2(a, b)(_ && _)
          case "+"  => Vec.Linear(List(1L -> a, 1L -> b), 0)
          case "-"  => val d = diff(a, b); Vec.IfV(Vec.Compare(d, false), Vec.const(0L), d)
          case "="  => Vec.Compare(diff(a, b), true)
          case "!=" => Vec.Compare(Vec.Compare(diff(a, b), true), true)
          case "<=" => Vec.Compare(diff(a, b), false)
          case ">=" => Vec.Compare(diff(b, a), false)
          case "<"  => Vec.Compare(diff(a, b, 1), false)
          case ">"  => Vec.Compare(diff(b, a, 1), false)

    /** The value of e from the values of its references. */
    def value(e: E, look: E.Ref => Long): Long = e match
      case E.Num(n)      => n
      case r: E.Ref      => look(r)
      case E.Not(x)      => if value(x, look) == 0 then 1 else 0
      case E.If(c, y, n) => if value(c, look) != 0 then value(y, look) else value(n, look)
      case E.Bin(op, l, r) =>
        val (a, b) = (value(l, look), value(r, look))
        def bit(x: Boolean) = if x then 1L else 0L
        op match
          case "|" => bit(a != 0 || b != 0)
          case "&" => bit(a != 0 && b != 0)
          case "+" => a + b
          case "-" => math.max(a - b, 0)
          case "%" => if b > 0 then a % b else fail("% by 0")
          case "=" => bit(a == b)
          case "!=" => bit(a != b)
          case "<=" => bit(a <= b)
          case ">=" => bit(a >= b)
          case "<" => bit(a < b)
          case ">" => bit(a > b)

    def refs(e: E): List[E.Ref] = e match
      case r: E.Ref      => List(r)
      case E.Num(_)      => Nil
      case E.Not(x)      => refs(x)
      case E.Bin(_, l, r) => refs(l) ++ refs(r)
      case E.If(c, y, n) => refs(c) ++ refs(y) ++ refs(n)

    def conjuncts(e: E): List[E] = e match
      case E.Bin("&", l, r) => conjuncts(l) ++ conjuncts(r)
      case x                => List(x)
    object Back:
      def unapply(e: E): Option[Long] = e match
        case E.Bin("=", E.Ref("pos", true), E.Bin("-", E.Ref("pos", false), E.Num(c))) if c > 0 => Some(c)
        case E.Bin("=", E.Bin("-", E.Ref("pos", false), E.Num(c)), E.Ref("pos", true)) if c > 0 => Some(c)
        case _ => None

    def attention(pick: Pick, score: E, value0: E): Vec =
      // a - c is 0 for a < c, so pos@j = pos@i - c also selects BOS near the start; j < i excludes position 0 itself.
      val (steps, others) = conjuncts(score).partitionMap { case Back(c) => Left(c); case x => Right(x) }
      val rest = others.reduceOption(E.Bin("&", _, _)).getOrElse(E.Num(1))
      val all = (refs(rest) ++ refs(value0)).distinct
      val (js, is) = all.partition(_.j)
      def code(rs: List[E.Ref]): Vec = Vec.MapV(rs.map(r => ref(r.name)), xs => xs.mkString(","))
      def decode(q: Value, k: Value): E.Ref => Long =
        def part(rs: List[E.Ref], v: Value) =
          if rs.isEmpty then Map.empty else rs.zip(v.toString.split(",").map(_.toLong)).toMap
        val m = part(is, q) ++ part(js, k)
        r => m(r)
      val (q, k) = (code(is), code(js))
      steps.distinct match
        case Nil =>
          val picked = Vec.Attend(pick, k, q, k, (x, y) => value(rest, decode(x, y)) != 0, true, Some("none"))
          Vec.MapV(List(q, picked), { xs =>
            if xs(1) == "none" then 0L else if value(value0, decode(xs(0), xs(1))) != 0 then 1L else 0L })
        case List(c) =>
          val near = Vec.Attend(Pick.First, Vec.const(0L), Vec.const(0L), k, (_, _) => true, true, Some("none"))
          val far = Vec.Shift(k, c.toInt, "start")
          Vec.MapV(List(q, far, near), { xs =>
            val y = if xs(1) == "start" then xs(2) else xs(1) // before position c: BOS
            if y == "none" then 0L
            else
              val d = decode(xs(0), y)
              if value(rest, d) != 0 && value(value0, d) != 0 then 1L else 0L })
        case _ => fail("two different distances in one score")

    for (raw, n) <- source.linesIterator.zipWithIndex do
      val line = raw.takeWhile(_ != '#').trim
      if line.nonEmpty then
        try
          if line.startsWith("alphabet ") then
            alphabet = line.stripPrefix("alphabet ").trim.split("\\s+").toList.map(_.stripPrefix("\"").stripSuffix("\""))
          else if line.startsWith("output ") then output = Some(line.stripPrefix("output ").trim)
          else
            val eq = line.indexOf('=')
            if eq < 0 then fail("expected 'name = definition', 'alphabet ...' or 'output ...'")
            val name = line.take(eq).trim
            if !name.matches("[A-Za-z_][A-Za-z0-9_]*") || name == "pos" || name == "true" || name == "false" || name == "bos" then
              fail(s"invalid name '$name'")
            if defined.contains(name) then fail(s"'$name' is defined twice")
            val body = line.drop(eq + 1).trim
            defined(name) =
              if body == "bos" then Vec.MapV(List(token), xs => if xs.head == "<s>" then 1L else 0L)
              else if body.matches("symbol\\s.*") then
                val s = body.drop(6).trim.stripPrefix("\"").stripSuffix("\"")
                Vec.MapV(List(token), xs => if xs.head == s then 1L else 0L)
              else
                val p = P(body)
                if p.word("leftmost") || p.word("rightmost") then
                  val pick = if p.word("leftmost") then Pick.First else Pick.Last
                  val List(s, v) = p.arguments(2): @unchecked
                  attention(pick, s, v)
                else if p.word("psum") then
                  val List(e) = p.arguments(1): @unchecked
                  if refs(e).exists(r => !r.j && p.marked) then fail("psum reads position j only")
                  Vec.Sum(Vec.const(0L), Vec.const(0L), build(e), (_, _) => true)
                else
                  val e = p.whole()
                  if refs(e).exists(_.j) then fail("@j outside an attention")
                  build(e)
            last = name
        catch case e: VariantError => throw VariantError(s"line ${n + 1}: ${e.getMessage}")
    if alphabet.isEmpty then fail("missing 'alphabet ...'")
    val out = output.getOrElse(last)
    Program(alphabet.map(l => (l: Value) -> l), Some("<s>"), maxLength, defined.getOrElse(out, fail(s"unknown output '$out'")))

  private final class P(text: String):
    private val toks: Vector[String] =
      val out = Vector.newBuilder[String]
      var i = 0
      while i < text.length && !text.substring(i).isBlank do
        Tokens.findPrefixMatchOf(text.substring(i)) match
          case Some(m) => out += m.matched.trim; i += m.end
          case None    => throw VariantError(s"unexpected text '${text.substring(i)}'")
      out.result()
    private var i = 0
    val marked: Boolean = text.contains("@i")
    private def peek = if i < toks.length then toks(i) else ""
    private def op(s: String): Boolean = if peek == s then { i += 1; true } else false
    private def expect(s: String): Unit = if !op(s) then throw VariantError(s"expected '$s' at '${toks.drop(i).mkString(" ")}'")

    def word(s: String): Boolean = toks.headOption.contains(s) && toks.lift(1).contains("(")
    def arguments(n: Int): List[E] =
      i = 2
      val out = List.tabulate(n) { k => if k > 0 then expect(","); expr() }
      expect(")")
      end()
      out
    def whole(): E = { val e = expr(); end(); e }
    private def end(): Unit = if i < toks.length then throw VariantError(s"unexpected '${toks.drop(i).mkString(" ")}'")

    private def expr(): E =
      val c = left(List("|"), () => left(List("&"), () => not()))
      if op("?") then { val y = expr(); expect(":"); E.If(c, y, expr()) } else c
    private def left(ops: List[String], next: () => E): E =
      var l = next()
      while ops.contains(peek) do { val o = peek; i += 1; l = E.Bin(o, l, next()) }
      l
    private def not(): E = if op("!") then E.Not(not()) else comparison()
    private def comparison(): E =
      val l = sum()
      val ops = List("<=", ">=", "!=", "<", ">", "=")
      if ops.contains(peek) then { val o = peek; i += 1; E.Bin(o, l, sum()) } else l
    private def sum(): E = left(List("+", "-"), () => left(List("%"), () => atom()))
    private def atom(): E =
      val t = peek
      i += 1
      if t == "(" then { val e = expr(); expect(")"); e }
      else if t == "true" then E.Num(1) else if t == "false" then E.Num(0)
      else if t.nonEmpty && t.forall(_.isDigit) then E.Num(t.toLong)
      else if t.nonEmpty && (t.head.isLetter || t.head == '_') then E.Ref(t.takeWhile(_ != '@'), t.endsWith("@j"))
      else throw VariantError(s"unexpected '$t'")
