package raspv.variants

/** The syntax of the original RASP (Weiss, Goldberg and Yahav, Thinking Like
  * Transformers, ICML 2021), as its grammar RASP.g4 defines it. Three rules differ
  * from Python: `not` binds tighter than comparisons, `and` and `or` have the same
  * precedence, and `in` binds weaker than `x if c else y`, which associates to the left. */
object RaspSyntax:
  enum Expr:
    case Str(s: String)
    case Num(text: String)
    case Var(name: String)
    case Index(x: Expr, i: Expr)
    case Call(f: Expr, args: List[Expr])
    /** not, -, +, round, indicator, len */
    case Unary(op: String, x: Expr)
    /** ^ * / % + - == <= >= < > and or in */
    case Binary(op: String, l: Expr, r: Expr)
    case If(yes: Expr, cond: Expr, no: Expr)
    case Select(key: Expr, query: Expr, op: String)
    case Aggregate(sel: Expr, seq: Expr, default: Option[Expr])
    case ListOf(xs: List[Expr])
    case DictOf(xs: List[(Expr, Expr)])
    case ListComp(value: Expr, names: List[String], over: Expr)
    case DictComp(key: Expr, value: Expr, names: List[String], over: Expr)
    case Range(xs: List[Expr])
    case Zip(xs: List[Expr])

  enum Stmt:
    case Eval(line: Int, e: Expr)
    case Assign(line: Int, names: List[String], values: List[Expr])
    case Def(line: Int, name: String, params: List[String], body: List[Stmt], result: List[Expr])
    case For(line: Int, names: List[String], over: Expr, body: List[Stmt])
    case Load(line: Int, file: String)

  private enum Kind:
    case Id, Word, Int, Float, Text, Op, End
  private final case class Tok(kind: Kind, text: String, line: Int)

  /** Tokens that contain their parenthesis: `select (` is a call of a variable named select. */
  private val Openers = List("select(", "aggregate(", "range(", "zip(", "len(")
  /** Words that the grammar never reads as names. */
  private val Words = Set("not", "round", "indicator", "and", "or", "if", "else", "in", "for", "def", "return", "load", "draw",
    "set", "show", "example", "examples", "selector", "on", "off", "exit", "quit")
  private val Ops = List("==", "<=", ">=", "!=") ++ "()[]{};,:=<>+-*/%^".map(_.toString)

  private def tokens(text: String): Vector[Tok] =
    val out = Vector.newBuilder[Tok]
    var (i, line) = (0, 1)
    def fail(m: String) = throw VariantError(s"line $line: $m")
    def isIdStart(c: Char) = c < 128 && (c.isLetter || c == '_')
    def isId(c: Char) = isIdStart(c) || c >= '0' && c <= '9'
    while i < text.length do
      val c = text(i)
      if c == '\n' then { line += 1; i += 1 }
      else if c == ' ' || c == '\t' || c == '\r' then i += 1
      else if c == '#' then while i < text.length && text(i) != '\n' do i += 1
      else if c == '"' then
        val end = text.indexWhere(x => x == '"' || x == '\n' || x == '\r', i + 1)
        if end < 0 || text(end) != '"' then fail("a string without its closing quote")
        val s = text.substring(i + 1, end)
        if s.exists(_ < ' ') then fail("a control character in a string")
        out += Tok(Kind.Text, s, line)
        i = end + 1
      else if text.startsWith("s-op", i) then fail("'s-op' is a keyword of RASP; write s - op for a difference")
      else if c >= '0' && c <= '9' then
        val m = """\d+(\.\d+)?""".r.findPrefixOf(text.substring(i)).get
        out += Tok(if m.contains('.') then Kind.Float else Kind.Int, m, line)
        i += m.length
      else if isIdStart(c) then
        Openers.find(text.startsWith(_, i)) match
          case Some(o) => out += Tok(Kind.Op, o, line); i += o.length
          case None =>
            val end = text.indexWhere(!isId(_), i) match { case -1 => text.length; case e => e }
            val s = text.substring(i, end)
            out += Tok(if Words(s) then Kind.Word else Kind.Id, s, line)
            i = end
      else Ops.find(text.startsWith(_, i)) match
        case Some(o) => out += Tok(Kind.Op, o, line); i += o.length
        case None    => fail(s"unexpected character '$c'")
    out += Tok(Kind.End, "end of file", line)
    out.result()

  def parse(text: String): List[Stmt] = P(tokens(text)).program()

  private final class P(toks: Vector[Tok]):
    import Expr.*
    private var i = 0
    private def peek = toks(i)
    private def fail(m: String) = throw VariantError(s"line ${peek.line}: $m")
    private def is(s: String) = (peek.kind == Kind.Op || peek.kind == Kind.Word) && peek.text == s
    private def take(s: String): Boolean = if is(s) then { i += 1; true } else false
    private def expect(s: String): Unit = if !take(s) then fail(s"expected '$s', found '${peek.text}'")
    private def id(): String =
      if peek.kind != Kind.Id then fail(s"expected a name, found '${peek.text}'")
      i += 1
      toks(i - 1).text

    def program(): List[Stmt] =
      val out = List.newBuilder[Stmt]
      while peek.kind != Kind.End do
        if is("exit") || is("quit") then i = toks.length - 1
        else if command() then ()
        else out ++= statement()
      out.result()

    /** The commands of the interactive prompt say how to print values, not what they are; they end with their line. */
    private def command(): Boolean =
      val here = peek.line
      val starts = is("set") || is("show") || is("example") || is("examples") || is("selector") ||
        peek.kind == Kind.Id && peek.text == "full" && toks(i + 1).text == "seq"
      if starts then while peek.kind != Kind.End && peek.line == here do i += 1
      starts

    private def statement(): Option[Stmt] =
      val line = peek.line
      if take("def") then
        val name = id()
        expect("(")
        val params = if is(")") then Nil else ids()
        expect(")")
        expect("{")
        val body = statements("return")
        expect("return")
        val result = exprs()
        expect(";")
        expect("}")
        Some(Stmt.Def(line, name, params, body, result))
      else if take("for") then
        val names = ids()
        expect("in")
        val over = expr(0)
        expect("{")
        val body = statements("}")
        expect("}")
        Some(Stmt.For(line, names, over, body))
      else if take("load") then
        if peek.kind != Kind.Text then fail("load needs a file name in quotes")
        val f = peek.text
        i += 1
        expect(";")
        Some(Stmt.Load(line, f))
      else if take("draw") then
        // Prints the layers of an s-op; it defines nothing.
        expect("(")
        exprs()
        expect(")")
        expect(";")
        None
      else
        val start = i
        if peek.kind == Kind.Id then
          val names = ids()
          if take("=") then
            val values = exprs()
            expect(";")
            return Some(Stmt.Assign(line, names, values))
          i = start
        val e = expr(0)
        expect(";")
        Some(Stmt.Eval(line, e))

    private def statements(end: String): List[Stmt] =
      val out = List.newBuilder[Stmt]
      while !is(end) do
        if peek.kind == Kind.End then fail(s"expected '$end'")
        out ++= statement()
      out.result()

    private def ids(): List[String] =
      var out = List(id())
      while is(",") && toks(i + 1).kind == Kind.Id do { i += 1; out ::= id() }
      out.reverse
    private def exprs(): List[Expr] =
      var out = List(expr(0))
      while take(",") do out ::= expr(0)
      out.reverse

    private val levels = Map("^" -> 9, "*" -> 8, "/" -> 8, "%" -> 7, "+" -> 6, "-" -> 6, "==" -> 5, "<=" -> 5, ">=" -> 5, ">" -> 5,
      "<" -> 5, "and" -> 4, "or" -> 4, "if" -> 3, "in" -> 2)

    /** Reads operators of at least this level; all of them associate to the left. */
    private def expr(min: Int): Expr =
      var l = primary()
      var go = true
      while go do
        if take("[") then { val x = expr(0); expect("]"); l = Index(l, x) }
        else if take("(") then
          val args = if is(")") then Nil else exprs()
          expect(")")
          l = Call(l, args)
        else
          val op = if peek.kind == Kind.Op || peek.kind == Kind.Word then peek.text else ""
          levels.get(op) match
            case Some(n) if n >= min =>
              i += 1
              if op == "if" then
                val c = expr(0)
                expect("else")
                l = If(l, c, expr(n + 1))
              else l = Binary(op, l, expr(n + 1))
            case _ => go = false
      l

    private def primary(): Expr =
      val t = peek
      i += 1
      t.kind match
        case Kind.Id               => Var(t.text)
        case Kind.Text             => Str(t.text)
        case Kind.Int | Kind.Float => Num(t.text)
        case Kind.End              => i -= 1; fail("unexpected end of file")
        case _ => t.text match
          case "("               => val e = expr(0); expect(")"); e
          case "not" | "-" | "+" => Unary(t.text, expr(10))
          case "round" | "indicator" =>
            expect("(")
            val e = expr(0)
            expect(")")
            Unary(t.text, e)
          case "len("            => val e = expr(0); expect(")"); Unary("len", e)
          case "range("          => val xs = exprs(); expect(")"); Range(xs)
          case "zip("            => val xs = exprs(); expect(")"); Zip(xs)
          case "select("         =>
            val k = expr(0)
            expect(",")
            val q = expr(0)
            expect(",")
            val op = peek.text
            if !Set("==", "<", ">", ">=", "<=", "!=")(op) then fail(s"expected a comparison, found '$op'")
            i += 1
            expect(")")
            Select(k, q, op)
          case "aggregate("      =>
            val s = expr(0)
            expect(",")
            val v = expr(0)
            val d = if take(",") then Some(expr(0)) else None
            expect(")")
            Aggregate(s, v, d)
          case "["               =>
            if take("]") then ListOf(Nil)
            else
              val e = expr(0)
              if take("for") then
                val names = ids()
                expect("in")
                val over = expr(0)
                expect("]")
                ListComp(e, names, over)
              else
                val rest = if take(",") then exprs() else Nil
                expect("]")
                ListOf(e :: rest)
          case "{"               =>
            def pair() = { val k = expr(0); expect(":"); (k, expr(0)) }
            if take("}") then DictOf(Nil)
            else
              val first = pair()
              if take("for") then
                val names = ids()
                expect("in")
                val over = expr(0)
                expect("}")
                DictComp(first._1, first._2, names, over)
              else
                var out = List(first)
                while take(",") do out ::= pair()
                expect("}")
                DictOf(out.reverse)
          case s                 => i -= 1; fail(s"unexpected '$s'")
