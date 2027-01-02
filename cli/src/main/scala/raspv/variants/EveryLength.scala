package raspv.variants

import raspv.crasp.{Ast, BoolAtomEqual, BoolRule, CountAtomConst, CountAtomCounting, CRASP, Evaluator, Syntax, ToLustre}
import raspv.drasp.{DraspLustre, Sequence}
import raspv.lustre.{BinaryOp, BoolLiteral, Expr, Not, Variable}

/** What a core program gives at every position: the value of one vector, or the one label whose bit is 1. */
enum Outputs:
  case OfValue(v: Vec)
  case OfLabels(xs: List[(String, Vec)])

/** A core program with an output at every position. Core programs read only earlier letters, so the output on a prefix is
  * the output on the word. `accept` of the program is not used. */
final case class CoreSequence(program: Program, outputs: Outputs)

/** The translation: a Boolean rule for every output, which holds (or, if `holds` is false, does not hold) where the program
  * gives it, or a count rule that is the output. */
final case class OutputRules(direct: Direct, symbols: List[(String, String, Boolean)], number: Option[String])

/** One program of `rasp verify --outputs sequence` for words of every length.
  *
  * An original RASP program that stops with an error gives ERROR at all positions, also at earlier ones. The translation
  * gives ERROR from that position on. At the last position both say the same, and two programs that agree there on every
  * word stop on the same words.
  *
  * The programs read only earlier letters. So they give the same outputs at every position of every word iff they give the
  * same one at the last position of every word, and Sequence.product states that for both programs in lockstep as one
  * property: an equation per output symbol, or one equation of the outputs if they are numbers without a bound. */
final class EveryLength private (val transducer: Transducer, names: Map[String, String],
    /** Is the output a number without a bound, and not one of finitely many symbols? */
    val isNumber: Boolean, translated: OutputRules) extends Sequence:

  def alphabet: Set[String] = names.values.toSet
  lazy val symbols: List[String] = translated.symbols.map(_._1)
  def hasCheck: Boolean = false
  def atStart: Option[Set[String]] = None
  def translate(positions: Int): raspv.drasp.Program = throw DraspLustre.Unsupported("no translation to D-RASP")
  def run(word: Vector[String]): Sequence.Run =
    val out = transducer.run(word)
    new Sequence.Run:
      def outputs(position: Int) = Set(out(position - 1))
      def check(position: Int) = true
      def valid(position: Int) = true

  def encode(inVar: String, codes: Map[String, Int], prefix: String): Sequence.Encoded =
    val d = translated.direct.copy(crasp = EveryLength.withRule(translated.direct.crasp))
    val any = d.crasp.boolRules.head.name
    val nodes = d.define(ToLustre.translate(d.crasp, EveryLength.Main, inVar, any, Some(names.map((l, x) => l -> codes(x)))),
      EveryLength.Main).nodes
    val (locals, equations) = Sequence.renamed(nodes.last, inVar, prefix)
    def rule(name: String, holds: Boolean): Expr = if holds then Variable(prefix + name) else Not(Variable(prefix + name))
    Sequence.Encoded(nodes.init, locals, equations, translated.symbols.map((x, r, holds) => x -> rule(r, holds)).toMap,
      BoolLiteral(true), BoolLiteral(true), translated.number.map(n => Variable(prefix + n)))

object EveryLength:
  private val Main = "program"

  /** `transducer` runs the program itself; `named` gives the letters of C-RASP the names that the comparison uses. */
  def core(c: CoreSequence, transducer: Transducer, named: Map[String, String]): EveryLength =
    if c.program.maxLength.isDefined then throw IllegalArgumentException("a program for words up to a length bound")
    val t = new ToCrasp(c.program)
    val number = c.outputs match
      case Outputs.OfValue(v)  => t.isNumber(v)
      case Outputs.OfLabels(_) => false
    EveryLength(transducer, named, number, t.outputRules(c.outputs, number))

  def crasp(c: CraspOutputs, transducer: Transducer): EveryLength =
    EveryLength(transducer, c.program.alphabet.map(a => a -> a).toMap, c.isNumber, c.rules)

  /** ToLustre needs a Boolean rule as its output. */
  private def withRule(c: CRASP): CRASP =
    if c.boolRules.nonEmpty then c
    else
      val name = Iterator.iterate("Any")(_ + "_").find(x => !c.countRules.exists(_.name.equalsIgnoreCase(x))).get
      c.copy(boolRules = List(BoolRule(name, BoolAtomEqual(CountAtomConst("0"), CountAtomConst("0")))))

/** The outputs of a C-RASP program: with a Boolean rule `rule`, 1 where the word up to there is accepted and 0 elsewhere;
  * with a count rule of that name, its number; else the symbols x of the rules Out_x. */
final class CraspOutputs(val program: CRASP, rule: String, file: String):
  private val names = program.boolRules.map(_.name)
  private val symbols = names.filter(_.startsWith("Out_")).map(n => n.stripPrefix("Out_") -> n)
  private val accepts = names.contains(rule)
  val isNumber: Boolean = !accepts && program.countRules.exists(_.name == rule)
  if !accepts && !isNumber && symbols.isEmpty then
    throw VariantError(s"no rule $rule and no rule Out_x for an output x in $file")
  // The evaluator ignores the case of rule names.
  for xs <- (names ++ program.countRules.map(_.name)).groupBy(_.toLowerCase).values if xs.length > 1 do
    throw VariantError(s"the rules ${xs.mkString(" and ")} differ only in case or have the same name")
  if !accepts && !isNumber then names.find(Set("Check", "Valid")).foreach(n =>
    throw VariantError(s"only raspv drasp verify reads the rule $n of a reference"))

  private val evaluator = Evaluator(program)
  def transducer: Transducer = Transducer(program.alphabet.toList.sorted, None, { w =>
    val s = evaluator.semantics(w)
    w.indices.map { i =>
      if accepts then (if s.ruleB(rule, i) then "1" else "0")
      else if isNumber then s.ruleC(rule, i).toString
      else CraspOutputs.show(symbols.collect { case (x, r) if s.ruleB(r, i) => x }) }.toVector })

  def rules: OutputRules =
    def zero(e: Syntax): Boolean = e match
      case CountAtomCounting(_, _, Some(0)) => true // ToLustre reads this end as the start
      case other                            => Ast.children(other).exists(zero)
    if program.boolRules.exists(r => zero(r.body)) || program.countRules.exists(r => zero(r.body)) then
      throw VariantError("a window #<(k,0) that ends at the current position")
    if accepts then OutputRules(Direct(program, Nil), List(("1", rule, true), ("0", rule, false)), None)
    else if isNumber then OutputRules(Direct(program, Nil), Nil, Some(rule))
    else OutputRules(Direct(program, Nil), symbols.map((x, r) => (x, r, true)), None)

object CraspOutputs:
  /** Not the name of an output: the rules of a C-RASP program may give none, or several. */
  def show(xs: List[String]): String = xs match
    case List(x) => x
    case Nil     => "(none)"
    case _       => xs.sorted.mkString("(", "|", ")")
