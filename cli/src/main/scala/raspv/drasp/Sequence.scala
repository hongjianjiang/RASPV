package raspv.drasp

import java.nio.file.{Files, Path}
import scala.collection.mutable
import raspv.brasp.{Brasp, CircuitLustre}
import raspv.crasp.{CRASP, Evaluator, Parser, ToLustre}
import raspv.lustre.{Application, BinaryOp, BoolLiteral, Check, Equation, Expr, IfThenElse, IntLiteral, LustreType, Node,
  Not, Parameter, Pre, Require, Variable}
import raspv.lustre.BinaryOperator as LOp

/** A program that gives a symbol at every position of a word and reads only earlier letters there, so that its outputs
  * on a prefix are the first outputs on the word. Two such programs give the same outputs on every word iff they give
  * the same output at the last position of every word, which a lockstep product states as an invariant: one
  * comparison per output symbol, joined into one property (Sequence.product).
  *
  * A reference may also restrict the comparison:
  *  - Valid: a word counts only if Valid holds at all its positions (a well-formed input);
  *  - Check: the outputs are compared only where Check holds.
  * In the relation "generates" the program reads its own output: at every position after a checked one, the letter
  * must be the output of the reference at the position before; other words do not count. If the next output is right
  * after every such word, then by induction a program that appends its output to the word generates what the reference
  * does, until the output is not a letter. */
trait Sequence:
  def alphabet: Set[String]
  def symbols: List[String]
  def hasCheck: Boolean
  /** The output before the first letter, if the language has one. */
  def atStart: Option[Set[String]]
  /** A D-RASP program for this many positions with the same outputs, where at most one rule Out_x holds. */
  def translate(positions: Int): Program
  def run(word: Vector[String]): Sequence.Run
  def encode(inVar: String, codes: Map[String, Int], prefix: String): Sequence.Encoded

object Sequence:
  /** The outputs at the positions 1, 2, ... of a word. A D-RASP program has at most one; the rules of a reference may
    * give several, which no program matches. */
  trait Run:
    def outputs(position: Int): Set[String]
    def check(position: Int): Boolean
    def valid(position: Int): Boolean

  /** Equations for one node, with names that start with the prefix; `nodes` are the nodes that they call.
    * `number`: the output itself, if it is a number without a bound. */
  final case class Encoded(nodes: List[Node], locals: List[Parameter], equations: List[Equation], symbols: Map[String, Expr],
      check: Expr, valid: Expr, number: Option[Expr] = None)

  def show(outputs: Set[String]): String = if outputs.isEmpty then "no output" else outputs.toList.sorted.mkString(" and ")

  private def unsupported(message: String): Nothing = throw DraspLustre.Unsupported(message)

  /** The body of a node with its streams renamed. */
  private[raspv] def renamed(n: Node, inVar: String, prefix: String): (List[Parameter], List[Equation]) =
    def ex(e: Expr): Expr = e match
      case Variable(x)         => if x == inVar then e else Variable(prefix + x)
      case Pre(x)              => Pre(ex(x))
      case Not(x)              => Not(ex(x))
      case BinaryOp(op, l, r)  => BinaryOp(op, ex(l), ex(r))
      case IfThenElse(c, t, f) => IfThenElse(ex(c), ex(t), ex(f))
      case Application(f, as)  => Application(f, as.map(ex))
      case other               => other
    ((n.variables ++ n.outputs).map(v => Parameter(prefix + v.name, v.tpe)),
      n.equations.map(e => Equation(prefix + e.lhs, ex(e.rhs))))

  /** A D-RASP program with a symbol output (Program.symbols). `widened` gives it enough positions for a word. */
  final class Drasp(program: Program, widened: (Program, Int) => Program) extends Sequence:
    private val output = program.symbols.getOrElse(throw DraspError("the program has no symbol output"))
    def alphabet: Set[String] = program.alphabet.toSet
    def symbols: List[String] = output.outputs
    def hasCheck: Boolean = false
    def translate(positions: Int): Program = widened(program, positions - 1)
    lazy val atStart: Option[Set[String]] = Some(Interpreter.run(program, Vector.empty).symbol(0).toSet)
    def run(word: Vector[String]): Run =
      val r = Interpreter.run(widened(program, word.length), word)
      new Run:
        def outputs(position: Int) = r.symbol(position).toSet
        def check(position: Int) = true
        def valid(position: Int) = true
    def encode(inVar: String, codes: Map[String, Int], prefix: String): Encoded =
      val names = symbols.indices.toList.map(k => s"out_$k")
      val node = DraspLustre.translateSymbols(program, "program", inVar, names, codes).node
      val (locals, equations) = renamed(node, inVar, prefix)
      Encoded(Nil, locals, equations, symbols.zip(names.map(n => Variable(prefix + n))).toMap, BoolLiteral(true),
        BoolLiteral(true))

  /** The rules of a reference: Out_x for every output symbol x, and optionally Check and Valid. */
  private def outputRules(names: List[String], where: String): List[(String, String)] =
    val rules = names.filter(_.startsWith("Out_")).map(n => n.stripPrefix("Out_") -> n)
    if rules.isEmpty then throw DraspError(s"$where has no rule Out_x for an output symbol x")
    rules

  final class Crasp(program: CRASP) extends Sequence:
    private val names = program.boolRules.map(_.name)
    private val outputs = outputRules(names, "the C-RASP program")
    // The evaluator ignores the case of rule names.
    for xs <- (names ++ program.countRules.map(_.name)).groupBy(_.toLowerCase).values if xs.length > 1 do
      throw DraspError(s"the rules ${xs.mkString(" and ")} differ only in case or have the same name")
    def alphabet: Set[String] = program.alphabet
    def symbols: List[String] = outputs.map(_._1)
    def hasCheck: Boolean = names.contains("Check")
    def atStart: Option[Set[String]] = None
    def translate(positions: Int): Program = FromCrasp.translate(program, positions = positions, symbols = outputs)
    private val evaluator = Evaluator(program)
    def run(word: Vector[String]): Run =
      val s = evaluator.semantics(word)
      def rule(name: String, position: Int) = !names.contains(name) || s.ruleB(name, position - 1)
      new Run:
        def outputs(position: Int) = Crasp.this.outputs.collect { case (x, r) if s.ruleB(r, position - 1) => x }.toSet
        def check(position: Int) = rule("Check", position)
        def valid(position: Int) = rule("Valid", position)
    def encode(inVar: String, codes: Map[String, Int], prefix: String): Encoded =
      val nodes = ToLustre.translate(program, "reference", inVar, outputs.head._2, Some(codes)).nodes
      val (locals, equations) = renamed(nodes.last, inVar, prefix)
      def rule(name: String) = if names.contains(name) then Variable(prefix + name) else BoolLiteral(true)
      Encoded(nodes.init, locals, equations, outputs.map((x, r) => x -> Variable(prefix + r)).toMap, rule("Check"), rule("Valid"))

  /** Every rule is encoded by its own direct circuit, which shares no code with the translation to D-RASP. */
  final class BraspRules(text: String) extends Sequence:
    private val program = Brasp.parse(text)
    private val names = program.defs.map(Brasp.nameOf)
    private val outputs = outputRules(names, "the B-RASP program")
    def alphabet: Set[String] = program.alphabet.toSet
    def symbols: List[String] = outputs.map(_._1)
    def hasCheck: Boolean = names.contains("Check")
    lazy val atStart: Option[Set[String]] =
      val values = Brasp.evaluate(program, Vector.empty)
      Some(outputs.collect { case (x, r) if values(r)(0) => x }.toSet)
    def translate(positions: Int): Program = FromBrasp.translate(program, positions, outputs)
    def run(word: Vector[String]): Run =
      val values = Brasp.evaluate(program, word)
      def rule(name: String, position: Int) = values.get(name).forall(_(position))
      new Run:
        def outputs(position: Int) = BraspRules.this.outputs.collect { case (x, r) if values(r)(position) => x }.toSet
        def check(position: Int) = rule("Check", position)
        def valid(position: Int) = rule("Valid", position)
    private def withOutput(rule: String): String =
      text.linesIterator.filterNot(_.matches("\\s*output(\\s.*)?")).mkString("", "\n", s"\noutput $rule\n")
    def encode(inVar: String, codes: Map[String, Int], prefix: String): Encoded =
      val used = outputs.map(_._2) ++ List("Check", "Valid").filter(names.contains)
      val parts = used.map { r =>
        val node = CircuitLustre.node(raspv.Cli.DraspReference.circuit(withOutput(r)), "reference", inVar, "out",
          program.alphabet, codes)
        renamed(node, inVar, s"$prefix${r}_")
      }
      def rule(name: String) = if names.contains(name) then Variable(s"$prefix${name}_out") else BoolLiteral(true)
      Encoded(Nil, parts.flatMap(_._1), parts.flatMap(_._2), outputs.map((x, r) => x -> Variable(s"$prefix${r}_out")).toMap,
        rule("Check"), rule("Valid"))

  /** A reference: .brasp, a D-RASP program (JSON), or else C-RASP. */
  def read(file: String, widened: (Program, Int) => Program): Sequence =
    val text = Files.readString(Path.of(file))
    if file.endsWith(".brasp") then BraspRules(text)
    else if text.stripLeading.startsWith("{") then Drasp(Codec.read(text), widened)
    else Crasp(Parser.parse(text))

  // -- the property ------------------------------------------------------------------------------------------

  /** Both programs in lockstep: at every instant where the reference checks, in a word that counts, every symbol is
    * an output of both or of neither. */
  def product(program: Sequence, reference: Sequence, generates: Boolean, codes: Map[String, Int]): raspv.lustre.Program =
    import raspv.crasp.{Properties, PyOrdering}
    val in = Variable(Properties.InVar)
    val p = program.encode(Properties.InVar, codes, "p_")
    val r = reference.encode(Properties.InVar, codes, "r_")
    val none = BoolLiteral(false)
    def and(xs: List[Expr]): Expr = xs.filter(_ != BoolLiteral(true)).reduceOption(BinaryOp(LOp.And, _, _)).getOrElse(BoolLiteral(true))
    def or(xs: List[Expr]): Expr = xs.reduceOption(BinaryOp(LOp.Or, _, _)).getOrElse(none)
    val letters = program.alphabet.toList.sorted(using PyOrdering)
    def is(a: String): Expr = BinaryOp(LOp.Eq, in, IntLiteral(codes(a)))
    val locals = mutable.ArrayBuffer.empty[Parameter]
    val equations = mutable.ArrayBuffer.empty[Equation]
    def stream(name: String, e: Expr): Expr =
      locals += Parameter(name, LustreType.Bool)
      equations += Equation(name, e)
      Variable(name)
    /** e at this and all earlier instants. */
    def always(name: String, e: Expr): Expr =
      if e == BoolLiteral(true) then e
      else stream(name, BinaryOp(LOp.Arrow, e, BinaryOp(LOp.And, Pre(Variable(name)), e)))
    val valid = always("word_valid", r.valid)
    val read =
      if !generates then BoolLiteral(true)
      else
        // The letter is the output of the reference at the position before, if that one was checked.
        val right = letters.map(a => is(a) -> r.symbols.get(a)).collect { case (now, Some(x)) => BinaryOp(LOp.And, now, Pre(x)) }
        val first = stream("output_read", BinaryOp(LOp.Arrow, BoolLiteral(true), BinaryOp(LOp.Or, Not(Pre(r.check)), or(right))))
        always("outputs_read", first)
    /** A number against symbols: it is the one symbol that is given. */
    def numbered(n: Expr, symbols: Map[String, Expr]): List[Expr] =
      val xs = symbols.toList.sortBy(_._1)
      or(xs.map(_._2)) :: xs.map((x, e) => BinaryOp(LOp.Eq, e,
        x.toLongOption.filter(_.toString == x).fold(none)(v => BinaryOp(LOp.Eq, n, IntLiteral(v.toString)))))
    val same = (p.number, r.number) match
      case (Some(x), Some(y)) => List(BinaryOp(LOp.Eq, x, y))
      case (Some(x), None)    => numbered(x, r.symbols)
      case (None, Some(y))    => numbered(y, p.symbols)
      case _ => (program.symbols ++ reference.symbols).distinct.map(x =>
        BinaryOp(LOp.Eq, p.symbols.getOrElse(x, none), r.symbols.getOrElse(x, none)))
    val counts = and(List(valid, read, r.check))
    val holds = if counts == BoolLiteral(true) then and(same) else BinaryOp(LOp.Or, Not(counts), and(same))
    val compare = Node(Properties.CompareNode, List(Parameter(Properties.InVar, LustreType.Int)),
      List(Parameter(Properties.CheckVar, LustreType.Bool)), p.locals ++ r.locals ++ locals,
      List(Require(letters.map(is).reduce[Expr](BinaryOp(LOp.Or, _, _)))),
      p.equations ++ r.equations ++ equations :+ Equation(Properties.CheckVar, holds), List(Check(Properties.CheckVar)))
    raspv.lustre.Program((p.nodes ++ r.nodes).distinctBy(_.name) :+ compare)

  // -- by running both programs --------------------------------------------------------------------------------

  /** The outputs at the last position of `word` differ. */
  final case class Difference(word: Vector[String], program: Set[String], reference: Set[String]):
    def explain: String = s"after it, the D-RASP interpreter gives ${show(program)} and the reference ${show(reference)}"

  /** Whether the word counts, by its run of the reference. */
  private def counts(r: Run, word: Vector[String], generates: Boolean): Boolean =
    (1 to word.length).forall(r.valid) && (!generates ||
      (1 until word.length).forall(i => !r.check(i) || r.outputs(i).contains(word(i))))

  def difference(program: Sequence, reference: Sequence, generates: Boolean, word: Vector[String]): Option[Difference] =
    val r = reference.run(word)
    val n = word.length
    if n == 0 || !r.check(n) || !counts(r, word, generates) then None
    else
      val (x, y) = (program.run(word).outputs(n), r.outputs(n))
      Option.when(x != y)(Difference(word, x, y))

  /** What the search saw: every word of at most `length` letters that counts; `finite` if no longer word counts. */
  final case class Searched(difference: Option[Difference], length: Int, words: Long, checked: Long, finite: Boolean,
      ambiguous: Option[Vector[String]])

  /** Runs both programs on the words that count, shortest first: up to maxLength, or while they have at most `steps`
    * letters in all. A word that does not count has no extension that does. */
  def search(program: Sequence, reference: Sequence, generates: Boolean, maxLength: Option[Int], steps: Int): Searched =
    import scala.util.boundary
    import boundary.break
    boundary {
      val letters = program.alphabet.toList.sorted
      var (words, checked, read, length) = (0L, 0L, 0L, 0)
      var ambiguous: Option[Vector[String]] = None
      // Each word with the letters that may follow it.
      var level = Vector(Vector.empty[String] -> letters)
      while level.nonEmpty && maxLength.forall(length < _) do
        val next = Vector.newBuilder[(Vector[String], List[String])]
        for (w, follow) <- level; a <- follow do
          val word = w :+ a
          if maxLength.isEmpty && read + word.length > steps then
            break(Searched(None, length, words, checked, false, ambiguous))
          read += word.length
          val r = reference.run(word)
          val n = word.length
          if r.valid(n) then
            words += 1
            val checks = r.check(n)
            val expected = if checks then r.outputs(n) else Set.empty[String]
            if checks then
              checked += 1
              if expected.size != 1 && ambiguous.isEmpty then ambiguous = Some(word)
              val actual = program.run(word).outputs(n)
              if actual != expected then break(Searched(Some(Difference(word, actual, expected)), n, words, checked, false, ambiguous))
            next += word -> (if generates && checks then letters.filter(expected.contains) else letters)
        level = next.result()
        length += 1
      Searched(None, length, words, checked, !level.exists(_._2.nonEmpty), ambiguous)
    }

  /** The symbols that the program appends to the word, and why it stopped. */
  def generate(program: Program, word: Vector[String], steps: Int, widened: (Program, Int) => Program): (List[String], String) =
    val out = mutable.ListBuffer.empty[String]
    var w = word
    while out.length < steps do
      Interpreter.run(widened(program, w.length), w).symbol(w.length) match
        case None => return (out.toList, "stopped: no single symbol has the largest logit")
        case Some(x) =>
          out += x
          if !program.alphabet.contains(x) then return (out.toList, s"stopped: $x is not a letter")
          w = w :+ x
    (out.toList, s"stopped: $steps symbols")
