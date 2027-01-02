package raspv.variants

import scala.collection.mutable

/** The part of Python that published Transformer Programs and np_rasp programs
  * use: functions, if/elif/else, return, assignments, and expressions with
  * lambdas, comprehensions, sets, tuples, dictionaries and keyword arguments. */
object MiniPython:
  enum Expr:
    case Num(value: BigDecimal)
    case Str(value: String)
    case Name(id: String)
    case Constant(value: Any) // True, False, None
    case Tuple(items: List[Expr])
    case Items(items: List[Expr])
    case SetOf(items: List[Expr])
    case Dict(items: List[(Expr, Expr)])
    case Unary(op: String, x: Expr)
    case Binary(op: String, l: Expr, r: Expr)
    case BoolOp(op: String, l: Expr, r: Expr)
    case Compare(first: Expr, rest: List[(String, Expr)])
    case IfExp(cond: Expr, yes: Expr, no: Expr)
    case Lambda(params: List[String], body: Expr)
    case Call(f: Expr, args: List[Expr], kwargs: List[(String, Expr)])
    case Attribute(x: Expr, name: String)
    case Index(x: Expr, index: Expr)
    case Slice(from: Option[Expr], to: Option[Expr])
    case Comprehension(body: Expr, target: List[String], source: Expr, conds: List[Expr])

  enum Stmt:
    case Def(name: String, params: List[(String, Option[Expr])], body: List[Stmt], line: Int)
    case Return(value: Expr, line: Int)
    case Assign(target: Expr, value: Expr, line: Int)
    case If(cond: Expr, yes: List[Stmt], no: List[Stmt], line: Int)
    case ExprStmt(value: Expr, line: Int)
    case Nothing

  private enum Tok:
    case Name(s: String)
    case Num(s: String)
    case Str(s: String)
    case Op(s: String)
    case Newline, Indent, Dedent, End
  import Tok.{Newline, Indent, Dedent, End}

  private val Operators = List("**", "//", "==", "!=", "<=", ">=", "->", "+=", "-=", "*=",
    "+", "-", "*", "/", "%", "(", ")", "[", "]", "{", "}", "<", ">", "=", ",", ":", ".", "&", "|", "~", "^", ";", "@")

  private def tokenize(text: String): Vector[(Tok, Int)] =
    val out = Vector.newBuilder[(Tok, Int)]
    var i = 0
    var line = 1
    var depth = 0
    var indents = List(0)
    var start = true
    def fail(m: String) = throw VariantError(s"line $line: $m")
    while i < text.length do
      if start && depth == 0 then
        var j = i
        while j < text.length && text(j) == ' ' do j += 1
        if j < text.length && text(j) == '\t' then fail("tabs are not supported")
        if j >= text.length then i = j
        else if text(j) == '\n' || text(j) == '\r' then { i = j + 1; if text(j) == '\n' then line += 1 }
        else if text(j) == '#' then
          while j < text.length && text(j) != '\n' do j += 1
          i = j
          if i < text.length then { i += 1; line += 1 }
        else
          val width = j - i
          if width > indents.head then { indents ::= width; out += ((Indent, line)) }
          while width < indents.head do { indents = indents.tail; out += ((Dedent, line)) }
          if width != indents.head then fail("inconsistent indentation")
          i = j
          start = false
      else
        val c = text(i)
        if c == '\n' then
          if depth == 0 then { out += ((Newline, line)); start = true }
          line += 1; i += 1
        else if c.isWhitespace then i += 1
        else if c == '#' then while i < text.length && text(i) != '\n' do i += 1
        else if c == '\\' && i + 1 < text.length && text(i + 1) == '\n' then { i += 2; line += 1 }
        else if c == '"' || c == '\'' then
          val at = line
          val triple = text.startsWith(c.toString * 3, i)
          val close = if triple then c.toString * 3 else c.toString
          i += close.length
          val sb = StringBuilder()
          while !text.startsWith(close, i) do
            if i >= text.length || (!triple && text(i) == '\n') then fail("unterminated string")
            if text(i) == '\\' && i + 1 < text.length then
              sb += (text(i + 1) match { case 'n' => '\n'; case 't' => '\t'; case x => x })
              i += 2
            else { if text(i) == '\n' then line += 1; sb += text(i); i += 1 }
          i += close.length
          out += ((Tok.Str(sb.toString), at))
        else if c.isDigit then
          val m = """\d+(\.\d*)?([eE][-+]?\d+)?""".r.findPrefixOf(text.substring(i, math.min(text.length, i + 64))).get
          out += ((Tok.Num(m), line)); i += m.length
        else if c.isLetter || c == '_' then
          var j = i
          while j < text.length && (text(j).isLetterOrDigit || text(j) == '_') do j += 1
          out += ((Tok.Name(text.substring(i, j)), line)); i = j
        else
          val op = Operators.find(text.startsWith(_, i)).getOrElse(fail(s"unexpected character '$c'"))
          if "([{".contains(op) then depth += 1 else if ")]}".contains(op) then depth -= 1
          out += ((Tok.Op(op), line)); i += op.length
    if !start then out += ((Newline, line))
    indents.init.foreach(_ => out += ((Dedent, line)))
    out += ((End, line))
    out.result()

  /** The words and signs of a text, without comments, blank lines and line breaks inside brackets. */
  def words(text: String): String = tokenize(text).map(_._1).mkString(" ")

  def parse(text: String): List[Stmt] = P(tokenize(text)).program()

  private final class P(toks: Vector[(Tok, Int)]):
    import Expr.*
    private var pos = 0
    private def peek = toks(pos)._1
    private def line = toks(pos)._2
    private def fail(m: String): scala.Nothing = throw VariantError(s"line $line: $m")
    private def isOp(s: String) = peek == Tok.Op(s)
    private def isKw(s: String) = peek == Tok.Name(s)
    private def eat(t: Tok): Boolean = if peek == t then { pos += 1; true } else false
    private def op(s: String): Boolean = eat(Tok.Op(s))
    private def kw(s: String): Boolean = eat(Tok.Name(s))
    private def expect(s: String): Unit = if !op(s) then fail(s"expected '$s'")
    private def identifier(): String = peek match
      case Tok.Name(s) => pos += 1; s
      case _           => fail("expected a name")

    def program(): List[Stmt] =
      val out = List.newBuilder[Stmt]
      while peek != End do out ++= statement()
      out.result()

    private def block(): List[Stmt] =
      expect(":")
      if eat(Newline) then
        if !eat(Indent) then fail("expected an indented block")
        val out = List.newBuilder[Stmt]
        while !eat(Dedent) do out ++= statement()
        out.result()
      else simple()

    private def statement(): List[Stmt] =
      val at = line
      if kw("def") then
        val name = identifier()
        expect("(")
        val params = List.newBuilder[(String, Option[Expr])]
        while !op(")") do
          val n = identifier()
          if op(":") then expr()
          params += ((n, if op("=") then Some(expr()) else None))
          if !isOp(")") then expect(",")
        if op("->") then expr()
        List(Stmt.Def(name, params.result(), block(), at))
      else if kw("if") then List(conditional(at))
      else simple()

    private def conditional(at: Int): Stmt =
      val c = expr()
      val yes = block()
      val here = line
      val no = if kw("elif") then List(conditional(here)) else if kw("else") then block() else Nil
      Stmt.If(c, yes, no, at)

    private def simple(): List[Stmt] =
      val at = line
      val s =
        if isKw("import") || isKw("from") then
          while peek != Newline do pos += 1
          Stmt.Nothing
        else if kw("pass") then Stmt.Nothing
        else if kw("return") then Stmt.Return(exprList(), at)
        else if List("for", "while", "with", "class", "try", "raise", "del", "global", "yield", "assert").exists(isKw) then
          fail(s"'${identifier()}' is not supported")
        else
          val e = exprList()
          if op("=") then
            val v = exprList()
            if isOp("=") then fail("chained assignments are not supported")
            Stmt.Assign(e, v, at)
          else List("+", "-", "*").find(o => op(o + "=")) match
            case Some(o) => Stmt.Assign(e, Binary(o, e, exprList()), at)
            case None    => Stmt.ExprStmt(e, at)
      val more = op(";") && peek != Newline
      if more then s :: simple()
      else { if !eat(Newline) then fail("unexpected text after a statement"); List(s) }

    private def exprList(): Expr =
      val first = expr()
      if !isOp(",") then first
      else
        val items = mutable.ListBuffer(first)
        while op(",") do if peek != Newline && !isOp("=") && !isOp(")") then items += expr()
        Tuple(items.toList)

    def expr(): Expr =
      if kw("lambda") then
        val params = mutable.ListBuffer.empty[String]
        while !op(":") do { params += identifier(); if !isOp(":") then expect(",") }
        Lambda(params.toList, expr())
      else
        val e = disjunction()
        if kw("if") then
          val c = disjunction()
          if !kw("else") then fail("expected 'else'")
          IfExp(c, e, expr())
        else e

    private def disjunction(): Expr =
      var l = conjunction()
      while kw("or") do l = BoolOp("or", l, conjunction())
      l
    private def conjunction(): Expr =
      var l = negation()
      while kw("and") do l = BoolOp("and", l, negation())
      l
    private def negation(): Expr = if kw("not") then Unary("not", negation()) else comparison()

    private def comparison(): Expr =
      val first = binary(0)
      val rest = mutable.ListBuffer.empty[(String, Expr)]
      var more = true
      while more do
        val o = List("==", "!=", "<=", ">=", "<", ">").find(op).orElse {
          if kw("in") then Some("in")
          else if isKw("not") && toks(pos + 1)._1 == Tok.Name("in") then { pos += 2; Some("not in") }
          else if kw("is") then Some(if kw("not") then "!=" else "==")
          else None
        }
        o match
          case Some(x) => rest += ((x, binary(0)))
          case None    => more = false
      if rest.isEmpty then first else Compare(first, rest.toList)

    private val levels = Vector(List("|"), List("^"), List("&"), List("+", "-"), List("*", "//", "/", "%"))
    private def binary(level: Int): Expr =
      if level == levels.length then unary()
      else
        var l = binary(level + 1)
        var o = levels(level).find(op)
        while o.isDefined do
          l = Binary(o.get, l, binary(level + 1))
          o = levels(level).find(op)
        l

    private def unary(): Expr =
      if op("-") then Unary("-", unary()) else if op("+") then unary() else if op("~") then Unary("~", unary())
      else
        val b = postfix(atom())
        if op("**") then Binary("**", b, unary()) else b

    private def postfix(start: Expr): Expr =
      var e = start
      var more = true
      while more do
        if op(".") then e = Attribute(e, identifier())
        else if op("(") then
          val args = mutable.ListBuffer.empty[Expr]
          val kwargs = mutable.ListBuffer.empty[(String, Expr)]
          while !op(")") do
            (peek, toks(pos + 1)._1) match
              case (Tok.Name(n), Tok.Op("=")) => pos += 2; kwargs += ((n, expr()))
              case _ =>
                val a = expr()
                args += (if isKw("for") then comprehension(a) else a)
            if !isOp(")") then expect(",")
          e = Call(e, args.toList, kwargs.toList)
        else if op("[") then
          def bound() = if isOp(":") || isOp("]") then None else Some(exprList())
          val from = bound()
          val index = if op(":") then Slice(from, bound()) else from.getOrElse(fail("empty index"))
          expect("]")
          e = Index(e, index)
        else more = false
      e

    private def comprehension(body: Expr): Expr =
      if !kw("for") then fail("expected 'for'")
      val target = mutable.ListBuffer.empty[String]
      val paren = op("(")
      while { target += identifier(); op(",") } do ()
      if paren then expect(")")
      if !kw("in") then fail("expected 'in'")
      val source = disjunction()
      val conds = mutable.ListBuffer.empty[Expr]
      while kw("if") do conds += disjunction()
      if isKw("for") then fail("nested comprehensions are not supported")
      Comprehension(body, target.toList, source, conds.toList)

    private def atom(): Expr =
      peek match
        case Tok.Num(s) => pos += 1; Num(BigDecimal(s))
        case Tok.Str(s) =>
          pos += 1
          val sb = StringBuilder(s)
          while (peek match { case Tok.Str(t) => sb ++= t; pos += 1; true; case _ => false }) do ()
          Str(sb.toString)
        case Tok.Name("True")  => pos += 1; Constant(true)
        case Tok.Name("False") => pos += 1; Constant(false)
        case Tok.Name("None")  => pos += 1; Constant(None)
        case Tok.Name(s)       => pos += 1; Name(s)
        case Tok.Op("(") =>
          pos += 1
          if op(")") then Tuple(Nil)
          else
            val e = expr()
            if isKw("for") then { val c = comprehension(e); expect(")"); c }
            else if isOp(",") then
              val items = mutable.ListBuffer(e)
              while op(",") do if !isOp(")") then items += expr()
              expect(")")
              Tuple(items.toList)
            else { expect(")"); e }
        case Tok.Op("[") =>
          pos += 1
          if op("]") then Items(Nil)
          else
            val e = expr()
            if isKw("for") then { val c = comprehension(e); expect("]"); c }
            else
              val items = mutable.ListBuffer(e)
              while op(",") do if !isOp("]") then items += expr()
              expect("]")
              Items(items.toList)
        case Tok.Op("{") =>
          pos += 1
          if op("}") then Dict(Nil)
          else
            val e = expr()
            if op(":") then
              val items = mutable.ListBuffer((e, expr()))
              while op(",") do if !isOp("}") then { val k = expr(); expect(":"); items += ((k, expr())) }
              expect("}")
              Dict(items.toList)
            else
              val items = mutable.ListBuffer(e)
              while op(",") do if !isOp("}") then items += expr()
              expect("}")
              SetOf(items.toList)
        case t => fail(s"unexpected $t")

/** The parts of the integers that the cuts c1 < ... < cn leave: each cut by itself and the numbers between, as
  * (least, largest) with None for no end. */
object Cuts:
  val MaxTuples = 400000
  type Part = (Option[Long], Option[Long])

  def parts(cuts: Set[Long]): List[Part] =
    val cs = cuts.toList.sorted
    if cs.exists(c => c.abs > (1L << 53) || c == Long.MinValue) then throw VariantError("a count or a position is compared with a number beyond 2^53")
    if cs.isEmpty then List((None, None))
    else
      val between = cs.zip(cs.tail).flatMap((a, b) => (Some(a), Some(a)) :: (if b > a + 1 then List((Some(a + 1), Some(b - 1))) else Nil))
      ((None, Some(cs.head - 1)) :: between) ++ List((Some(cs.last), Some(cs.last)), (Some(cs.last + 1), None))

  def sample(p: Part): Long = p._1.orElse(p._2).getOrElse(0L)
  def contains(p: Part, n: Long): Boolean = p._1.forall(_ <= n) && p._2.forall(_ >= n)

/** Runs MiniPython code. Values: Long, Boolean, String, List (tuples and
  * lists), Set, Map, Function, None, and Vec, a vector of the core language:
  * operators on a vector build the vector of the results, position by position. */
final class PythonEvaluator(globals: mutable.Map[String, Any]):
  import MiniPython.*

  trait Function:
    def apply(args: List[Any], kwargs: Map[String, Any]): Any

  final class Closure(val name: String, params: List[(String, Option[Any])], run: mutable.Map[String, Any] => Any)
      extends Function:
    val arity: Int = params.length
    def apply(args: List[Any], kwargs: Map[String, Any]): Any =
      if args.length > params.length then throw VariantError(s"too many arguments for $name")
      val env = mutable.HashMap.empty[String, Any]
      params.map(_._1).zip(args).foreach(env += _)
      kwargs.foreach { (k, v) =>
        if !params.exists(_._1 == k) || env.contains(k) then throw VariantError(s"unexpected argument $k of $name")
        env(k) = v
      }
      for (n, d) <- params if !env.contains(n) do env(n) = d.getOrElse(throw VariantError(s"$name needs the argument $n"))
      run(env)

  def native(f: (List[Any], Map[String, Any]) => Any): Function = (args, kwargs) => f(args, kwargs)

  private type Env = List[mutable.Map[String, Any]]

  /** Runs the statements at the top level. */
  def top(body: List[Stmt]): Unit = exec(body, List(globals))

  def define(d: Stmt.Def, env: Env = List(globals)): Closure =
    Closure(d.name, d.params.map((n, e) => n -> e.map(eval(_, env))), local =>
      exec(d.body, local :: env).getOrElse(None))

  /** Some(value) if a return was reached. */
  private def exec(body: List[Stmt], env: Env): Option[Any] =
    var rest = body
    var result: Option[Any] = None
    while result.isEmpty && rest.nonEmpty do
      rest.head match
        case d: Stmt.Def             => env.head(d.name) = define(d, env)
        case Stmt.Return(e, l)       => result = Some(at(l)(eval(e, env)))
        case Stmt.Assign(Expr.Name(n), e, l) => env.head(n) = at(l)(eval(e, env))
        case Stmt.Assign(Expr.Tuple(ts), e, l) => at(l) {
            val vs = sequence(eval(e, env))
            if vs.length != ts.length then throw VariantError("wrong number of values to unpack")
            ts.zip(vs).foreach {
              case (Expr.Name(n), v) => env.head(n) = v
              case _                 => throw VariantError("unsupported assignment")
            }
          }
        case Stmt.Assign(_, _, l)    => throw VariantError(s"line $l: unsupported assignment")
        case Stmt.If(c, yes, no, l)  =>
          at(l)(eval(c, env)) match
            case _: Vec => throw VariantError(s"line $l: a branch on a vector; use where or a conditional expression")
            case v      => result = exec(if truthy(v) then yes else no, env)
        case Stmt.ExprStmt(Expr.Str(_), _) => () // a docstring
        case Stmt.ExprStmt(e, l)     => at(l)(eval(e, env))
        case Stmt.Nothing            => ()
      rest = rest.tail
    result

  private def at[A](line: Int)(f: => A): A =
    try f
    catch case e: VariantError if !e.getMessage.startsWith("line ") => throw VariantError(s"line $line: ${e.getMessage}")

  def truthy(v: Any): Boolean = v match
    case p: Probe   => !equal(p, 0L)
    case b: Boolean => b
    case n: Long    => n != 0
    case s: String  => s.nonEmpty
    case None       => false
    case xs: Iterable[?] => xs.nonEmpty
    case _: Vec     => throw VariantError("the truth of a whole vector")
    case _          => true

  private def sequence(v: Any): List[Any] = v match
    case xs: List[?] => xs
    case xs: Set[?]  => xs.toList
    case _           => throw VariantError("not a list")

  /** Python's True and 1 are equal, also as members of sets and tuples. */
  def normal(v: Any): Any = v match
    case b: Boolean  => if b then 1L else 0L
    case xs: List[?] => xs.map(normal)
    case _           => v

  /** A number that stands for all numbers that compare in the same way with the constants met so far. Every
    * comparison tells the constant; any other use is refused. See Cutting. */
  private final class Probe(val value: Long, val met: Long => Unit)
  private final class NotCompared(what: String) extends RuntimeException(what)

  private var probing = false
  private def probed(v: Any): Boolean = probing && (v match
    case _: Probe       => true
    case xs: List[?]    => xs.exists(probed)
    case xs: Set[?]     => xs.exists(probed)
    case m: Map[?, ?]   => m.exists((k, x) => probed(k) || probed(x))
    case _              => false)

  /** a == b. Tells the constants of all components, also after the first difference. */
  private def equal(a: Any, b: Any): Boolean = (a, b) match
    case (_: Probe, _: Probe)   => throw NotCompared("two such numbers are compared with each other")
    case (x: Probe, c: Long)    => x.met(c); x.value == c
    case (c: Long, x: Probe)    => x.met(c); x.value == c
    case (xs: List[?], ys: List[?]) => xs.length == ys.length && xs.zip(ys).map(equal(_, _)).forall(identity)
    case (_: Set[?], _: Set[?]) | (_: Map[?, ?], _: Map[?, ?]) if probed(a) || probed(b) =>
      throw NotCompared("it is in a set or dictionary that is compared with another one")
    case _ => a == b // never equal if there is such a number on one side only

  /** The cuts of f (see Cutting): runs f on one number between each two neighbouring cuts, and on the cuts themselves,
    * until no comparison tells a new constant. Then all numbers of a part take the same way through f. */
  def cuts(f: Any, known: List[Option[List[Value]]]): List[Set[Long]] =
    val found = Array.fill(known.length)(Set.empty[Long])
    var size = -1
    probing = true
    try
      while size != found.map(_.size).sum do
        size = found.map(_.size).sum
        val parts = known.indices.toList.map(i => known(i).getOrElse(Cuts.parts(found(i)).map(Cuts.sample)))
        if parts.map(xs => BigInt(xs.length)).product > Cuts.MaxTuples then
          throw VariantError(s"a table with more than ${Cuts.MaxTuples} entries")
        val before = found.toList
        def go(rest: List[List[Value]], args: List[Any]): Unit = rest match
          case xs :: more =>
            val i = args.length
            for x <- xs do
              go(more, args :+ (if known(i).isDefined then x else Probe(x.asInstanceOf[Long], c => found(i) += c)))
          case Nil => call(f, args) match
            // The number itself as the result is a constant only where it equals a cut.
            case p: Probe =>
              val at = args.indexWhere(_.asInstanceOf[AnyRef] eq p)
              if size == found.map(_.size).sum && !before(at)(p.value) then throw NotCompared("the function returns it")
            case r => if probed(r) then throw NotCompared("the function returns it in a list, set or dictionary")
        go(parts, Nil)
      found.toList
    catch case e: NotCompared =>
      throw VariantError("an unbounded number (a count or a position) is used as a symbol, and not only in comparisons with " +
        s"constants: ${e.getMessage}; pass --max-length N to verify words up to length N")
    finally probing = false

  def value(v: Any): Value = normal(v) match
    case n: Long   => n
    case s: String => s
    case x         => throw VariantError(s"expected a number or a string, not $x")

  def vec(v: Any): Vec = v match
    case x: Vec => x
    case x      => Vec.const(value(x))

  private def isVec(v: Any) = v.isInstanceOf[Vec]

  private def linear(terms: List[(Long, Any)], c: Long = 0): Vec =
    val (vs, cs) = terms.partition((_, v) => isVec(v))
    val const = cs.map((k, v) => k * Values.num(value(v))).sum + c
    val ks = vs.map(_._1)
    val xs = vs.map((_, v) => vec(v))
    if xs.forall(finite) then Vec.MapV(xs, ys => ks.zip(ys).map((k, y) => k * Values.num(y)).sum + const)
    else Vec.Linear(ks.zip(xs), const)
  private def negate(v: Vec): Vec = Vec.Compare(v, true)
  /** 1 where the vector is not 0. */
  private def bool(v: Any): Vec = negate(negate(vec(v)))

  def binary(op: String, l: Any, r: Any): Any =
    if probed(l) || probed(r) then throw NotCompared(s"it is an operand of '$op'")
    else if isVec(l) || isVec(r) then
      (op, l, r) match
        case ("+", _, _) => linear(List(1L -> l, 1L -> r))
        case ("-", _, _) => linear(List(1L -> l, -1L -> r))
        case ("*", _, k) if !isVec(k) => linear(List(Values.num(value(k)) -> l))
        case ("*", k, _) if !isVec(k) => linear(List(Values.num(value(k)) -> r))
        case ("%", p: Vec.Pos, m) if !isVec(m) && Values.num(value(m)) > 0 => Vec.PosMod(Values.num(value(m)).toInt)
        case ("&" | "|", _, _) => logic(if op == "&" then "and" else "or", bool(l), bool(r))
        case _ => Vec.MapV(List(vec(l), vec(r)), xs => value(binary(op, xs(0), xs(1))))
    else (op, normal(l), normal(r)) match
      case ("+", a: Long, b: Long)  => a + b
      case ("+", a: String, b: String) => a + b
      case ("+", a: List[?], b: List[?]) => a ++ b
      case ("-", a: Long, b: Long)  => a - b
      case ("*", a: Long, b: Long)  => a * b
      case ("//", a: Long, b: Long) if b != 0 => Math.floorDiv(a, b)
      case ("%", a: Long, b: Long) if b != 0  => Math.floorMod(a, b)
      case ("**", a: Long, b: Long) if b >= 0 && b < 63 => BigInt(a).pow(b.toInt).toLong
      case ("&", a: Long, b: Long)  => a & b
      case ("|", a: Long, b: Long)  => a | b
      case ("^", a: Long, b: Long)  => a ^ b
      case _ => throw VariantError(s"unsupported operands of '$op'")

  /** and / or on truth values given as 0/1 vectors. */
  private def logic(op: String, l: Vec, r: Vec): Vec =
    if op == "and" then Vec.MapV(List(l, r), xs => if xs.forall(_ != 0L) then 1L else 0L)
    else Vec.MapV(List(l, r), xs => if xs.exists(_ != 0L) then 1L else 0L)

  def compare(op: String, l: Any, r: Any): Any =
    if isVec(l) || isVec(r) then
      def strings(v: Any) = v.isInstanceOf[String]
      op match
        case "in" | "not in" if !isVec(r) =>
          Vec.MapV(List(vec(l)), xs => value(compare(op, xs.head, r)))
        case _ if strings(l) || strings(r) || l.isInstanceOf[Vec.Token] || r.isInstanceOf[Vec.Token] =>
          Vec.MapV(List(vec(l), vec(r)), xs => value(compare(op, xs(0), xs(1))))
        case "==" => Vec.Compare(linear(List(1L -> l, -1L -> r)), true)
        case "!=" => negate(Vec.Compare(linear(List(1L -> l, -1L -> r)), true))
        case "<=" => Vec.Compare(linear(List(1L -> l, -1L -> r)), false)
        case ">=" => Vec.Compare(linear(List(1L -> r, -1L -> l)), false)
        case "<"  => Vec.Compare(linear(List(1L -> l, -1L -> r), 1), false)
        case ">"  => Vec.Compare(linear(List(1L -> r, -1L -> l), 1), false)
        case _    => throw VariantError(s"unsupported comparison '$op' of vectors")
    else
      val (a, b) = (normal(l), normal(r))
      op match
        case "=="     => equal(a, b)
        case "!="     => !equal(a, b)
        case "in"     => member(a, r)
        case "not in" => !member(a, r)
        case _ => (a, b) match
          case (x: Long, y: Long) => op match
            case "<" => x < y
            case "<=" => x <= y
            case ">" => x > y
            case ">=" => x >= y
          case (x: Probe, c: Long) => x.met(c); truthy(compare(op, x.value, c))
          case (c: Long, x: Probe) => x.met(c); truthy(compare(op, c, x.value))
          case _ if probed(a) || probed(b) => throw NotCompared(s"'$op' compares it with something that is no constant number")
          case _ => throw VariantError(s"unsupported comparison '$op'")

  private def member(a: Any, r: Any): Boolean = r match
    case xs: Iterable[?] if !r.isInstanceOf[Map[?, ?]] && (probed(a) || probed(r)) =>
      xs.toList.map(x => equal(normal(x), a)).exists(identity)
    case m: Map[?, ?] if probed(a) || probed(r) =>
      m.keys.toList.map(equal(_, a)).exists(identity)
    case _: String if probed(a) => throw NotCompared("it is searched in a string")
    case xs: Set[?]    => xs.asInstanceOf[Set[Any]].contains(a)
    case xs: List[?]   => xs.exists(x => normal(x) == a)
    case m: Map[?, ?]  => m.asInstanceOf[Map[Any, Any]].contains(a)
    case s: String     => a.isInstanceOf[String] && s.contains(a.asInstanceOf[String])
    case _             => throw VariantError("'in' needs a set, list, dictionary or string")

  def call(f: Any, args: List[Any], kwargs: Map[String, Any] = Map.empty): Any = f match
    case g: Function => g(args, kwargs)
    case _           => throw VariantError("not a function")

  def eval(e: Expr, env: Env): Any = e match
    case Expr.Num(v)      => if v.isWhole then v.toLongExact else throw VariantError(s"$v is not an integer")
    case Expr.Str(s)      => s
    case Expr.Constant(v) => v
    case Expr.Name(n)     =>
      env.collectFirst { case m if m.contains(n) => m(n) }.getOrElse(throw VariantError(s"unknown name '$n'"))
    case Expr.Tuple(xs)   => xs.map(eval(_, env))
    case Expr.Items(xs)   => xs.map(eval(_, env))
    case Expr.SetOf(xs)   => xs.map(x => normal(eval(x, env))).toSet
    case Expr.Dict(xs)    => xs.map((k, v) => normal(eval(k, env)) -> eval(v, env)).toMap
    case Expr.Unary(op, x) =>
      val v = eval(x, env)
      op match
        case "not" => if isVec(v) then negate(vec(v)) else !truthy(v)
        case "-"   => binary("*", v, -1L)
        // numpy's ~ on a Boolean vector; on integers it would be the bitwise complement
        case _     => if isVec(v) then negate(vec(v)) else throw VariantError("'~' on a number")
    case Expr.Binary(op, l, r) => binary(op, eval(l, env), eval(r, env))
    case Expr.BoolOp(op, l, r) =>
      val a = eval(l, env)
      if isVec(a) then
        val b = eval(r, env)
        if op == "and" then choose(a, b, a) else choose(a, a, b)
      else if truthy(a) == (op == "and") then eval(r, env) else a
    case Expr.Compare(first, rest) =>
      var left = eval(first, env)
      val parts = rest.map { (op, x) =>
        val right = eval(x, env)
        val v = compare(op, left, right)
        left = right
        v
      }
      if parts.exists(isVec) then parts.map(vec).reduceLeft(logic("and", _, _)) else parts.forall(truthy)
    case Expr.IfExp(c, yes, no) =>
      val v = eval(c, env)
      if isVec(v) then choose(v, eval(yes, env), eval(no, env)) else if truthy(v) then eval(yes, env) else eval(no, env)
    case Expr.Lambda(ps, body) => Closure("lambda", ps.map(_ -> None), local => eval(body, local :: env))
    case Expr.Call(f, args, kwargs) =>
      call(eval(f, env), args.map(eval(_, env)), kwargs.map((k, v) => k -> eval(v, env)).toMap)
    case Expr.Index(x, i) => (eval(x, env), eval(i, env)) match
      case (_, k) if probed(k) => throw NotCompared("it is an index")
      case (m: Map[?, ?], k) =>
        def look(k: Any) = m.asInstanceOf[Map[Any, Any]].getOrElse(normal(k), throw VariantError(s"no key $k"))
        if isVec(k) then Vec.MapV(List(vec(k)), xs => value(look(xs.head))) else look(k)
      case (xs: List[?], k: Long) =>
        val j = if k < 0 then xs.length + k.toInt else k.toInt
        if j < 0 || j >= xs.length then throw VariantError("index out of range") else xs(j)
      case _ => throw VariantError("unsupported indexing")
    case _ => throw VariantError("unsupported expression")

  def choose(c: Any, yes: Any, no: Any): Vec =
    val (a, b) = (vec(yes), vec(no))
    if finite(a) && finite(b) then Vec.MapV(List(bool(c), a, b), xs => if xs(0) != 0L then xs(1) else xs(2))
    else Vec.IfV(bool(c), a, b)

  /** Finite by construction, whatever the length of the word. */
  def finite(v: Vec): Boolean = v match
    case _: Vec.Pos | _: Vec.Linear | _: Vec.IfV | _: Vec.Sum => false
    case _ => true
