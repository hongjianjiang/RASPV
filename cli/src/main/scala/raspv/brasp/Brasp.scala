package raspv.brasp

import scala.collection.mutable

/** B-RASP programs in the text syntax of the brasp project
  * (brasp/src/main/scala/brasp/BraspText.scala) with its reference semantics
  * (Brasp.evaluate): ports for the D-RASP translation. Positions are 0..n,
  * BOS at 0; attention looks at j < i, and an empty choice gives false; a
  * word is accepted when the output holds at position n. */
object Brasp:
  enum Position:
    case I, J

  enum Expr:
    case Const(value: Boolean)
    case Ref(name: String, position: Position)
    case Not(arg: Expr)
    case And(args: List[Expr])
    case Or(args: List[Expr])

  enum Def:
    case Bos(name: String)
    case Symbol(name: String, symbol: String)
    case Bool(name: String, expr: Expr)
    case Rightmost(name: String, score: Expr, value: Expr)
    case Leftmost(name: String, score: Expr, value: Expr)

  final case class Program(defs: List[Def], output: String, alphabet: List[String])

  final class BraspError(message: String) extends RuntimeException(message)

  def nameOf(d: Def): String = d match
    case Def.Bos(n)             => n
    case Def.Symbol(n, _)       => n
    case Def.Bool(n, _)         => n
    case Def.Rightmost(n, _, _) => n
    case Def.Leftmost(n, _, _)  => n

  /** The references of an expression from left to right, with repeats. One builder for the whole
    * expression: the largest verification instances nest expressions tens of thousands of levels deep,
    * where concatenating the lists of the subexpressions takes quadratic time. */
  def refs(e: Expr): List[Expr.Ref] =
    val out = List.newBuilder[Expr.Ref]
    def collect(x: Expr): Unit = x match
      case r: Expr.Ref   => out += r
      case Expr.Const(_) => ()
      case Expr.Not(y)   => collect(y)
      case Expr.And(ys)  => ys.foreach(collect)
      case Expr.Or(ys)   => ys.foreach(collect)
    collect(e)
    out.result()

  def refs(d: Def): List[Expr.Ref] = d match
    case Def.Bos(_) | Def.Symbol(_, _) => Nil
    case Def.Bool(_, e)                => refs(e)
    case Def.Rightmost(_, s, v)        => refs(s) ++ refs(v)
    case Def.Leftmost(_, s, v)         => refs(s) ++ refs(v)

  def validate(p: Program): Unit =
    if p.defs.isEmpty then throw BraspError("'program' must not be empty")
    val defined = mutable.LinkedHashSet.empty[String]
    for d <- p.defs do
      val name = nameOf(d)
      if name.isEmpty || defined.contains(name) then throw BraspError(s"duplicate or empty subprogram name: '$name'")
      for r <- refs(d) if !defined.contains(r.name) do
        throw BraspError(s"reference to undefined or later subprogram: '${r.name}'")
      defined += name
    if !defined.contains(p.output) then throw BraspError("'output' must name a subprogram")
    if p.alphabet.distinct.length != p.alphabet.length || p.alphabet.exists(_.isEmpty) then
      throw BraspError("'alphabet' must contain distinct non-empty symbols")

  // -- semantics -------------------------------------------------------------------

  def evaluate(p: Program, word: IndexedSeq[String]): Map[String, Vector[Boolean]] =
    validate(p)
    val values = mutable.HashMap.empty[String, Vector[Boolean]]
    def eval(e: Expr, i: Int, j: Int): Boolean = e match
      case Expr.Const(x)               => x
      case Expr.Ref(n, Position.I)     => values(n)(i)
      case Expr.Ref(n, Position.J)     => values(n)(j)
      case Expr.Not(x)                 => !eval(x, i, j)
      case Expr.And(xs)                => xs.forall(eval(_, i, j))
      case Expr.Or(xs)                 => xs.exists(eval(_, i, j))
    for d <- p.defs do
      values(nameOf(d)) = Vector.tabulate(word.length + 1) { i =>
        d match
          case Def.Bos(_)       => i == 0
          case Def.Symbol(_, s) => i > 0 && word(i - 1) == s
          case Def.Bool(_, e)   => eval(e, i, i)
          case Def.Rightmost(_, s, v) =>
            (0 until i).filter(j => eval(s, i, j)).maxOption.exists(j => eval(v, i, j))
          case Def.Leftmost(_, s, v) =>
            (0 until i).filter(j => eval(s, i, j)).minOption.exists(j => eval(v, i, j))
      }
    values.toMap

  def accepts(p: Program, word: IndexedSeq[String]): Boolean = evaluate(p, word)(p.output)(word.length)

  // -- text syntax -------------------------------------------------------------------

  def parse(source: String): Program =
    var alphabet: Option[List[String]] = None
    var output: Option[String] = None
    val defs = mutable.ArrayBuffer.empty[Def]
    for (raw, index) <- source.linesIterator.zipWithIndex do
      val hash = raw.indexOf('#')
      val line = (if hash < 0 then raw else raw.substring(0, hash)).trim
      if line.nonEmpty then
        try
          if line == "alphabet" || line.startsWith("alphabet ") then
            if alphabet.isDefined then throw BraspError("'alphabet' declared more than once")
            alphabet = Some(LineParser(line.stripPrefix("alphabet")).symbols())
          else if line == "output" || line.startsWith("output ") then
            if output.isDefined then throw BraspError("'output' declared more than once")
            output = Some(LineParser(line.stripPrefix("output")).soleIdentifier())
          else
            val eq = line.indexOf('=')
            if eq < 0 then throw BraspError("expected 'name = expression', 'alphabet SYM...', or 'output NAME'")
            val name = line.substring(0, eq).trim
            if !isIdentifier(name) then throw BraspError(s"invalid subprogram name: '$name'")
            defs += LineParser(line.substring(eq + 1)).definition(name)
        catch case e: BraspError => throw BraspError(s"line ${index + 1}: ${e.getMessage}")
    if defs.isEmpty then throw BraspError("a .brasp program must define at least one subprogram")
    val program = Program(defs.toList, output.getOrElse(nameOf(defs.last)),
      alphabet.getOrElse(throw BraspError("missing 'alphabet SYM...' declaration")))
    validate(program)
    program

  private def isIdentifier(text: String): Boolean =
    text.nonEmpty && (text.head.isLetter || text.head == '_') && text.forall(c => c.isLetterOrDigit || c == '_')

  private final class LineParser(text: String):
    private var pos = 0
    private def fail(message: String): Nothing = throw BraspError(message)
    private def atEnd: Boolean = pos >= text.length
    private def peek: Char = text(pos)
    private def skipSpaces(): Unit = while !atEnd && text(pos).isWhitespace do pos += 1

    private def identifier(): String =
      skipSpaces()
      if atEnd || !(peek.isLetter || peek == '_') then fail(s"expected an identifier at '${text.substring(pos)}'")
      val start = pos
      while !atEnd && (peek.isLetterOrDigit || peek == '_') do pos += 1
      text.substring(start, pos)

    private def symbol(): String =
      skipSpaces()
      if atEnd then fail("expected a symbol")
      if peek == '"' then
        pos += 1
        val start = pos
        while !atEnd && peek != '"' do pos += 1
        if atEnd then fail("unterminated quoted symbol")
        val value = text.substring(start, pos)
        pos += 1
        value
      else
        val start = pos
        while !atEnd && !text(pos).isWhitespace && !"(),".contains(text(pos)) do pos += 1
        if pos == start then fail(s"expected a symbol at '${text.substring(pos)}'")
        text.substring(start, pos)

    private def expect(c: Char): Unit =
      skipSpaces()
      if atEnd || peek != c then fail(s"expected '$c'")
      pos += 1

    private def tryChar(c: Char): Boolean =
      skipSpaces()
      if !atEnd && peek == c then
        pos += 1
        true
      else false

    def symbols(): List[String] =
      val out = mutable.ArrayBuffer.empty[String]
      skipSpaces()
      while !atEnd do
        out += symbol()
        skipSpaces()
      if out.isEmpty then fail("'alphabet' needs at least one symbol")
      out.toList

    def soleIdentifier(): String =
      val name = identifier()
      skipSpaces()
      if !atEnd then fail(s"unexpected trailing text: '${text.substring(pos)}'")
      name

    def definition(name: String): Def =
      skipSpaces()
      val start = pos
      val leading = if !atEnd && (peek.isLetter || peek == '_') then Some(identifier()) else None
      val result = leading match
        case Some("bos")       => Def.Bos(name)
        case Some("symbol")    => Def.Symbol(name, symbol())
        case Some("const")     => Def.Bool(name, Expr.Const(literal()))
        case Some("rightmost") => val (s, v) = attention(); Def.Rightmost(name, s, v)
        case Some("leftmost")  => val (s, v) = attention(); Def.Leftmost(name, s, v)
        case _ =>
          pos = start
          Def.Bool(name, or(predicate = false))
      skipSpaces()
      if !atEnd then fail(s"unexpected trailing text: '${text.substring(pos)}'")
      result

    private def literal(): Boolean = identifier() match
      case "true"  => true
      case "false" => false
      case other   => fail(s"expected 'true' or 'false', got '$other'")

    private def attention(): (Expr, Expr) =
      expect('(')
      val score = or(predicate = true)
      expect(',')
      val value = or(predicate = true)
      expect(')')
      (score, value)

    private def or(predicate: Boolean): Expr =
      var operands = List(and(predicate))
      while tryChar('|') do operands = operands :+ and(predicate)
      if operands.length == 1 then operands.head else Expr.Or(operands)

    private def and(predicate: Boolean): Expr =
      var operands = List(not(predicate))
      while tryChar('&') do operands = operands :+ not(predicate)
      if operands.length == 1 then operands.head else Expr.And(operands)

    private def not(predicate: Boolean): Expr =
      if tryChar('!') then Expr.Not(not(predicate)) else atom(predicate)

    private def atom(predicate: Boolean): Expr =
      skipSpaces()
      if atEnd then fail("expected an expression")
      if peek == '(' then
        pos += 1
        val inner = or(predicate)
        expect(')')
        inner
      else
        identifier() match
          case "true"  => Expr.Const(true)
          case "false" => Expr.Const(false)
          case name =>
            var position = Position.I
            if tryChar('@') then
              if !predicate then fail("ordinary Boolean program expressions cannot specify a position")
              position = identifier() match
                case "i"   => Position.I
                case "j"   => Position.J
                case other => fail(s"expected 'i' or 'j' after '@', got '$other'")
            Expr.Ref(name, position)
