package raspv.variants

import java.nio.file.{Files, Path}
import raspv.{Args, Cli}
import raspv.crasp.{CRASP, Evaluator, Parser, Properties}

/** `raspv rasp ...`: the original RASP, Transformer Programs, RASP-L and S-RASP. Each program is
  * translated into C-RASP, whose routes then verify it. */
object VariantCli:
  val Dialects = List("auto", "rasp", "transformer-program", "rasp-l", "s-rasp", "crasp")

  def options(p: Args.Parser): Unit =
    val rasp = p.command("rasp", "RASP, Transformer Programs, RASP-L and S-RASP tools (through C-RASP)")
    rasp.subcommands("operation")
    def source(c: Args.Parser): Unit =
      c.option("--dialect", "rasp (.rasp of Weiss et al.), transformer-program (.py of Friedman et al.), rasp-l " +
        "(np_rasp .py), s-rasp (.srasp or .brasp) or crasp; default: by the file", default = "auto", choices = Dialects)
      c.option("--label", "the label that means accept, for a Transformer Program (default T) or for a RASP program " +
        "(default: accept where the output is true)")
      c.option("--output", "the s-op whose value at the last position decides, for RASP (default: the last one assigned)")
      c.option("--alphabet", "the input symbols of a RASP program, separated by spaces, for example \"( )\" or \"a=( b=)\" " +
        "with their C-RASP letters (default: the comment # alphabet: ... of the program)")
      c.option("--function", "the function that means accept, for RASP-L (default accept)", default = "accept")
      c.option("--output-rule", "the output rule of a C-RASP program (default Out)", default = "Out")
      c.option("--max-length", "read words of at most this many letters and reject longer ones; needed when a " +
        "count or a position is used as a symbol (a Transformer Program with scores for positions has its own bound, and one " +
        "without may compare counts with constants in tables and predicates)",
        typeName = "positive", conv = Cli.positive)
    val translate = rasp.command("translate", "translate a program into C-RASP")
    translate.positional("input", typeName = "absolute", conv = Cli.absolute)
    translate.option("--out", "write the C-RASP program to this file instead of printing it", typeName = "absolute",
      conv = Cli.absolute)
    val evaluate = rasp.command("eval", "evaluate a program on a word")
    evaluate.positional("input", typeName = "absolute", conv = Cli.absolute)
    evaluate.positional("word", "letters, separated by spaces if longer than one character; - reads one word per line " +
      "from the standard input")
    val score = rasp.command("score", "accuracy of a program on a +,word / -,word dataset")
    score.positional("input", typeName = "absolute", conv = Cli.absolute)
    score.positional("data", typeName = "absolute", conv = Cli.absolute)
    val check = rasp.command("check", "compare the program with its C-RASP translation on short and random words")
    check.positional("input", typeName = "absolute", conv = Cli.absolute)
    check.option("--random-words", "random longer words (default 200)", default = 200, typeName = "nonnegative",
      conv = Cli.nonnegative)
    check.option("--random-length", "their largest length (default 30)", default = 30, typeName = "positive",
      conv = Cli.positive)
    check.option("--seed", default = 0, typeName = "int", conv = Cli.int)
    val verify = rasp.command("verify", "verify a program against another one, in any of these languages, on " +
      "nonempty words; with a length bound, on the words up to that length")
    verify.positional("relation", choices = List("equivalent", "subset", "disjoint"))
    verify.positional("input", typeName = "absolute", conv = Cli.absolute)
    verify.positional("other", typeName = "absolute", conv = Cli.absolute)
    verify.option("--route", Cli.craspRouteHelp("chc") + "; search: run both programs on every word up to the length bound, " +
      "merging words that lead to the same states, without a solver. Without --route, programs that the Horn-clause routes " +
      "cannot read go to kind2", choices = Cli.CraspRoutes :+ "search")
    verify.flag("--count", "with --route search: go on after a counterexample and count all of them")
    verify.option("--timeout", "seconds for the solver", default = 120, typeName = "positive", conv = Cli.positive)
    verify.option("--kind2", "Kind2 executable (default: KIND2_BIN, workspace kind2/bin/kind2, or PATH)")
    verify.option("--eldarica", "Eldarica executable")
    verify.option("--z3", "Z3 executable")
    verify.option("--lustre", "with --outputs sequence and no length bound: also write what the solver reads to this file (Lustre, or " +
      "SMT-LIB for the Horn-clause routes)", typeName = "absolute", conv = Cli.absolute)
    verify.option("--min-length", "with --outputs sequence: leave out words of fewer letters (default 1)", default = 1,
      typeName = "positive", conv = Cli.positive)
    for c <- List(evaluate, verify) do
      c.option("--outputs", "accept: does the program accept the word?; sequence: its output at every position of the word, " +
        "where programs may look ahead; verify then compares the outputs with a solver on words of every length, for programs that " +
        "read only earlier letters, or with --max-length by running both programs on every word up to that length",
        default = "accept", choices = List("accept", "sequence"))
    for c <- List(check, verify) do
      c.option("--max-words", "first run both programs on this many shortest words (default 5000)", default = 5000,
        typeName = "nonnegative", conv = Cli.nonnegative)
    List(translate, evaluate, score, check, verify).foreach(source)
    val learn = rasp.command("learn", "learn a RASP, RASP-L, S-RASP or C-RASP program or a Transformer Program from labelled words")
    val synthesize = rasp.command("synthesize", "learn a RASP, RASP-L, S-RASP or C-RASP program or a Transformer Program, verify it against a reference on " +
      "words of every length, add the counterexample to the data, and repeat until PROVED")
    for c <- List(learn, synthesize) do
      c.option("--dialect", "the language of the learned program", required = true, choices = Synthesis.Targets.map(_.name))
      c.option("--data", "+,word / -,word samples", required = true, typeName = "absolute", conv = Cli.absolute)
      c.option("--alphabet", "comma-separated letters, for example a,b", required = true)
      c.option("--out", "the learned program; for a Transformer Program NAME.py, with its weights in NAME_weights.csv", required = true, typeName = "absolute", conv = Cli.absolute)
      c.option("--seed", "decides between programs of the same size (default 0)", default = 0, typeName = "int", conv = Cli.int)
      c.option("--effort", "how many candidates to keep, as a factor (default 1)", default = 1, typeName = "positive",
        conv = Cli.positive)
    for c <- List(learn, synthesize) do
      c.option("--learner", "bottom-up: the four stages of the search (default); growing: where they find no program that fits, " +
        "more stages, as in drasp synthesize", default = "bottom-up", choices = List("bottom-up", "growing"))
    synthesize.option("--more-words", "after a counterexample, add at most this many other words on which the program is wrong " +
      "(default 40 with --learner growing, else 0)", typeName = "nonnegative", conv = Cli.nonnegative)
    synthesize.option("--reference", "the program that defines the language, in any language of raspv rasp", required = true,
      typeName = "absolute", conv = Cli.absolute)
    synthesize.option("--rounds", "maximum learn-verify rounds (default 10)", default = 10, typeName = "positive",
      conv = Cli.positive)
    synthesize.option("--log", "write one JSON line per round to this file", typeName = "absolute", conv = Cli.absolute)
    synthesize.option("--route", Cli.craspRouteHelp("chc"), default = "chc", choices = Cli.CraspRoutes)
    synthesize.option("--timeout", "seconds per verification call (default 120)", default = 120, typeName = "positive",
      conv = Cli.positive)
    synthesize.option("--max-length", "after an UNKNOWN of the solver, compare the programs on every word of at most this " +
      "many letters", typeName = "positive", conv = Cli.positive)
    synthesize.option("--max-words", "first run both programs on this many shortest words (default 5000)", default = 5000,
      typeName = "nonnegative", conv = Cli.nonnegative)
    synthesize.option("--unknown-retries", "after an UNKNOWN verification, learn another program at most this many times " +
      "(default 2)", default = 2, typeName = "nonnegative", conv = Cli.nonnegative)
    synthesize.option("--kind2", "Kind2 executable")
    synthesize.option("--eldarica", "Eldarica executable")
    synthesize.option("--z3", "Z3 executable")

  final case class Source(label: Option[String], function: String, outputRule: String, maxLength: Option[Int], dialect: String,
      output: Option[String] = None, alphabet: Option[String] = None)

  /** A program that decides words by its own semantics, and its C-RASP translation. */
  final class Loaded(val letters: List[String], val maxLength: Option[Int], val accepts: Seq[String] => Boolean,
      val crasp: () => CRASP, val output: String, val machine: (Vector[String], Int) => Search.Machine,
      /** The letters of the symbols of a RASP program. */
      val symbols: Map[String, String] = Map.empty,
      /** The translation that may need Lustre, where crasp() gives an error. */
      lustre: Option[() => Direct] = None):
    def direct(): Direct = lustre.fold(Direct(crasp(), Nil))(_())
    /** The letters of a word, which may also be written with the symbols of the program. */
    def read(word: String): List[String] =
      val xs = if word.exists(_.isWhitespace) then word.trim.split("\\s+").toList else word.map(_.toString).toList
      if !xs.forall(letters.contains) && xs.forall(symbols.contains) then xs.map(symbols) else xs

  private def dialect(file: String, s: Source): String =
    if s.dialect != "auto" then s.dialect
    else if file.endsWith(".crasp") then "crasp"
    else if file.endsWith(".brasp") || file.endsWith(".srasp") then "s-rasp"
    else if file.endsWith(".rasp") then "rasp"
    else if TransformerPrograms.isTransformerProgram(Files.readString(Path.of(file))) then "transformer-program"
    else if file.endsWith(".py") then "rasp-l"
    else throw VariantError(s"unknown kind of program: $file; pass --dialect")

  def load(file: String, s: Source): Loaded =
    val path = Path.of(file)
    val text = Files.readString(path)
    val dialect = this.dialect(file, s)
    if dialect == "crasp" then
      val c = Parser.parse(text)
      if !c.boolRules.exists(_.name == s.outputRule) then throw VariantError(s"no Boolean rule ${s.outputRule} in $file")
      val e = Evaluator(c)
      Loaded(c.alphabet.toList.sorted, None, w => e.accepts(w, s.outputRule), () => c, s.outputRule,
        Search.CraspMachine(c, s.outputRule, _, _))
    else
      val p0 = dialect match
        case "rasp"                =>
          Rasp.parse(text, s.output, s.label, s.alphabet, s.maxLength, path.toAbsolutePath.getParent)
        case "transformer-program" => TransformerPrograms.read(path, s.label.getOrElse("T"))
        case "rasp-l"              => RaspL.parse(text, s.function, s.maxLength)
        case _                     => SRasp.parse(text, s.maxLength)
      val p = p0.copy(maxLength = (p0.maxLength.toList ++ s.maxLength).minOption)
      val run = Interpreter(p)
      lazy val c = ToCrasp.direct(p)
      Loaded(p.letters.sorted, p.maxLength, run.accepts, () => ToCrasp.crasp(c), "Out", Search.CoreMachine(p, _, _),
        if dialect == "rasp" then p.alphabet.map((v, l) => v.toString.tail -> l).toMap else Map.empty, Some(() => c))

  /** Makes copies of a program that gives an output at every position. */
  def loadSequence(file: String, s: Source): () => Transducer =
    val path = Path.of(file)
    lazy val text = Files.readString(path)
    dialect(file, s) match
      case "rasp" => () => RaspRun.parse(text, s.output, s.alphabet, s.maxLength, path.toAbsolutePath.getParent)
      case "transformer-program" =>
        if s.label.isDefined then throw VariantError("--label has no meaning with --outputs sequence")
        () => TransformerPrograms.readSequence(path)
      case "rasp-l" => () => Transducer.causal(RaspL.parse(text, s.function, s.maxLength))
      case "s-rasp" => () => Transducer.causal(SRasp.parse(text, s.maxLength))
      case _ =>
        lazy val p = CraspOutputs(Parser.parse(text), s.outputRule, file)
        () => p.transducer

  /** The same program for words of every length; an error if it looks ahead or has no translation. `symbol` names the
    * letters that the comparison of the programs uses. */
  def loadEveryLength(file: String, s: Source, run: Transducer, symbol: String => String): EveryLength =
    val path = Path.of(file)
    def text = Files.readString(path)
    def core(c: CoreSequence) = EveryLength.core(c, run, c.program.letters.map(l => l -> symbol(l)).toMap)
    def plain(p: Program) = core(CoreSequence(p, Outputs.OfValue(p.accept)))
    dialect(file, s) match
      case "rasp"                => core(Rasp.sequence(text, s.output, s.alphabet, path.toAbsolutePath.getParent))
      case "transformer-program" => core(TransformerPrograms.everyLength(path))
      case "rasp-l"              => plain(RaspL.parse(text, s.function))
      case "s-rasp"              => plain(SRasp.parse(text))
      case _                     => EveryLength.crasp(CraspOutputs(Parser.parse(text), s.outputRule, file), run)

  /** Words by length, then alphabetically, from length 1. */
  def words(letters: List[String]): Iterator[List[String]] =
    Iterator.iterate(LazyList(List.empty[String]))(ws => ws.flatMap(w => letters.map(l => w :+ l))).drop(1).flatten

  private def show(w: Seq[String]) = w.mkString(" ")

  def run(op: String, ns: Map[String, Any]): Int =
    def str(k: String) = ns(k).asInstanceOf[String]
    def opt(k: String) = Option(ns.getOrElse(k, null)).map(_.asInstanceOf[String])
    def num(k: String) = ns(k).asInstanceOf[Int]
    if op == "learn" || op == "synthesize" then
      return Learning.run(op == "synthesize", Learning.Options(Synthesis.Targets.find(_.name == str("dialect")).get, str("data"),
        str("alphabet"), str("out"), num("seed"), num("effort"), str("learner") == "growing"),
        ns + ("more_words" -> Option(ns.getOrElse("more_words", null)).getOrElse(if str("learner") == "growing" then 40 else 0)))
    val s = Source(opt("label"), str("function"), str("output_rule"), Option(ns("max_length")).map(_.asInstanceOf[Int]),
      str("dialect"), opt("output"), opt("alphabet"))
    if ns.get("outputs").contains("sequence") then
      val a = loadSequence(str("input"), s)
      return if op == "eval" then { evaluate(a(), words(str("word"))); 0 }
      else sequences(str("input"), str("other"), s, str("relation"), num("min_length"), num("timeout"), ns("count") == true, num("max_words"),
        opt("kind2"), opt("lustre"), opt("route"), opt("eldarica"), opt("z3"))
    if ns.get("min_length").exists(_ != 1) then throw VariantError("--min-length needs --outputs sequence")
    val p = load(str("input"), s)
    if p.symbols.exists((x, l) => x != l) then
      System.err.println("letters: " + p.symbols.toList.sortBy(_._2).map((x, l) => s"$l = $x").mkString(", "))
    op match
      case "translate" =>
        val text = ToCrasp.show(p.crasp())
        opt("out") match
          case Some(f) =>
            Files.writeString(Path.of(f), text)
            val c = p.crasp()
            println(s"wrote $f: ${c.boolRules.length} Boolean rules, ${c.countRules.length} count rules")
          case None => print(text)
        0
      case "eval" =>
        words(str("word")).foreach(w => println(if p.accepts(p.read(w)) then "ACCEPT" else "REJECT"))
        0
      case "score" =>
        val rows = Cli.readDataset(str("data"))
        val wrong = rows.filter((w, label) => p.accepts(p.read(w)) != label)
        wrong.take(5).foreach((w, _) => println(s"wrong: $w"))
        println(s"${rows.length - wrong.length} of ${rows.length} words correct")
        0
      case "check" => check(p, num("max_words"), num("random_words"), num("random_length"), num("seed"))
      case _       => verify(p, load(str("other"), s), str("relation"), opt("route"), num("timeout"), num("max_words"),
        opt("kind2"), opt("eldarica"), opt("z3"), ns("count") == true)

  private def words(argument: String): Iterator[String] =
    if argument == "-" then scala.io.Source.stdin.getLines else Iterator(argument)

  private def evaluate(p: Transducer, words: Iterator[String]): Unit =
    for word <- words do
      val w = if word.exists(_.isWhitespace) then word.trim.split("\\s+").toVector else word.map(_.toString).toVector
      if w.isEmpty then throw VariantError("the empty word has no output")
      w.find(!p.symbols.contains(_)).foreach(x => throw VariantError(s"'$x' is not in the alphabet ${show(p.symbols)}"))
      println(show(p.run(w)))

  /** Compares the outputs at every position: with a length bound by running both programs on every word up to it, and
    * without one by a solver (everyLength). */
  private def sequences(fileA: String, fileB: String, s: Source, relation: String, min: Int, seconds: Int, count: Boolean, maxWords: Int,
      kind2: Option[String], textOut: Option[String], route: Option[String], eldarica: Option[String], z3: Option[String]): Int =
    val (first, second) = (loadSequence(fileA, s), loadSequence(fileB, s))
    if relation != "equivalent" then throw VariantError("--outputs sequence compares programs with 'equivalent' only")
    val (x0, y0) = (first(), second())
    // Programs with other symbols, such as ( and a, are compared by their letters.
    val byLetters = x0.symbols.toSet != y0.symbols.toSet
    if byLetters && x0.letters.toSet != y0.letters.toSet then
      throw VariantError(s"the programs read different alphabets: ${show(x0.symbols)} and ${show(y0.symbols)}")
    def a() = if byLetters then first().onLetters else first()
    def b() = if byLetters then second().onLetters else second()
    val (x, y) = (a(), b())
    val max = (s.maxLength.toList ++ x.maxLength ++ y.maxLength).minOption.getOrElse {
      for (given_, option) <- List((count, "--count"), (min > 1, "--min-length"), (route.contains("search"), "--route search")) if given_ do
        throw VariantError(s"$option with --outputs sequence needs a length bound; pass --max-length N")
      def load(file: String, t: Transducer) =
        loadEveryLength(file, s, t, if byLetters then identity else t.letters.zip(t.symbols).toMap)
      return everyLength(x, y, () => (load(fileA, x), load(fileB, y)), maxWords, seconds, kind2, textOut, route,
        Cli.DraspSolvers(route.getOrElse(DefaultRoute), eldarica, z3))
    }
    if min > max then throw VariantError(s"--min-length $min is more than the length bound $max")
    System.err.println(s"every position of the words of $min to $max letters")
    val r = Sequences.compare(() => a(), () => b(), x.symbols.toVector, min, max, count, seconds)
    for c <- r.counts do
      System.err.println(s"length ${c.length}: ${c.wrong} of ${c.words} words differ" +
        (if c.wrong > 0 then s"; at positions 1 to ${c.length}: ${c.positions.mkString(" ")}" else ""))
    if count && r.complete then
      val (wrong, all) = (r.counts.map(_.wrong).sum, r.counts.map(_.words).sum)
      val (cells, total) = (r.counts.map(_.positions.sum).sum, r.counts.map(c => c.words * c.length).sum)
      System.err.println(s"counterexamples: $wrong of $all words, $cells of $total positions")
    r.counterexample match
      case Some(w) =>
        difference(x, y, w, if !r.shortest then "" else if min == 1 then "shortest; " else "shortest of these; ") // by fresh copies
        println("REFUTED")
        2
      case None if r.complete => println("PROVED"); 0
      case None => println("UNKNOWN"); 3

  /** Prints the outputs of both programs on a word where they differ. */
  private def difference(x: Transducer, y: Transducer, w: Vector[String], note: String): Unit =
    val (u, v) = (x.run(w), y.run(w))
    val at = u.indices.find(i => u(i) != v(i)).getOrElse(throw IllegalStateException(s"two runs on ${show(w)} differ"))
    System.err.println(s"counterexample: ${show(w)} (${note}first difference at position ${at + 1})")
    System.err.println(s"  first program:  ${show(u)}")
    System.err.println(s"  second program: ${show(v)}")

  /** Compares the outputs on words of every length, first by running both programs on the shortest words. */
  private def everyLength(x: Transducer, y: Transducer, load: () => (EveryLength, EveryLength), maxWords: Int, seconds: Int,
      kind2: Option[String], textOut: Option[String], route: Option[String], solvers: Cli.DraspSolvers): Int =
    System.err.println("every position of the words of every length")
    words(x.symbols).take(maxWords).map(_.toVector).find(w => x.run(w) != y.run(w)) match
      case Some(w) =>
        difference(x, y, w, "shortest; ")
        println("REFUTED")
        return 2
      case None => if maxWords > 0 then System.err.println(s"no difference on the $maxWords shortest words")
    def unsupported(message: String): Int =
      // No difference was found on the words tried above, but that is no proof.
      System.err.println("to compare the programs on all words up to N letters, pass --max-length N")
      println(s"UNSUPPORTED: $message")
      1
    val codes = raspv.crasp.ToLustre.alphabetMap(x.symbols.toSet ++ Set(Properties.EndOfStream, Properties.Eternity))
    val product =
      try
        val (p, q) = load()
        System.err.println(if p.isNumber && q.isNumber then "the outputs are compared as numbers"
          else s"outputs: ${(p.symbols ++ q.symbols).distinct.length}, each with its own comparison in one property")
        raspv.drasp.Sequence.product(p, q, false, codes)
      catch
        case e: VariantError             => return unsupported(e.getMessage)
        case e: IllegalArgumentException => return unsupported(e.getMessage) // a window that ToLustre cannot read
    val out = Cli.Out(System.out, System.err)
    def confirm(w: List[String]): Unit = difference(x, y, w.toVector, "by the solver; ")
    // No fallback to Kind2: the Horn clauses here read large constants and select_closest too.
    if route.isEmpty then System.err.println(s"route: $DefaultRoute")
    val verdict =
      if solvers.route == "kind2" then Cli.draspKind2(product, codes, seconds, kind2, textOut, out, confirm)
      else Cli.draspHorn(product, x.symbols.toSet, codes, seconds, kind2, textOut, out, solvers, confirm)
    verdict.code

  def check(p: Loaded, maxWords: Int, randomWords: Int, randomLength: Int, seed: Int): Int =
    val d = p.direct()
    val translated: Seq[String] => Boolean =
      if d.races.nonEmpty then
        System.err.println("the translation is Lustre, not C-RASP")
        d.accepts(_, p.output)
      else
        // Through the printed text, so that the check covers the printer and the parser too.
        val e = Evaluator(Parser.parse(ToCrasp.show(d.crasp)))
        e.accepts(_, p.output)
    val random = scala.util.Random(seed)
    val letters = p.letters.toVector
    val top = p.maxLength.fold(randomLength)(_ + 1)
    val all = words(p.letters).take(maxWords) ++
      Iterator.fill(randomWords)(List.fill(1 + random.nextInt(top))(letters(random.nextInt(letters.length))))
    var n = 0
    val bad = all.find { w => n += 1; p.accepts(w) != translated(w) }
    bad match
      case Some(w) => println(s"DISAGREES on ${show(w)}"); 1
      case None    => println(s"AGREES on $n words"); 0

  private def violates(relation: String, a: Boolean, b: Boolean): Boolean = relation match
    case "equivalent" => a != b
    case "subset"     => a && !b
    case _            => a && b

  /** The route of `rasp verify` without --route, if the Horn clauses can express the programs; else kind2. */
  private val DefaultRoute = "chc"
  private def onlyKind2(reason: String): Unit = System.err.println(s"route: kind2, since the Horn-clause routes cannot read this: $reason")

  /** Without a route, DefaultRoute, or kind2 for what only that reads. */
  def verify(a: Loaded, b: Loaded, relation: String, route: Option[String], timeout: Int, maxWords: Int, kind2: Option[String],
      eldarica: Option[String], z3: Option[String], count: Boolean = false): Int =
    if a.letters != b.letters then
      throw VariantError(s"the programs read different alphabets: ${show(a.letters)} and ${show(b.letters)}")
    val bound = (a.maxLength.toList ++ b.maxLength).minOption
    bound.foreach(n => System.err.println(s"words of at most $n letters"))
    if route.contains("search") then
      return search(a, b, relation, bound.getOrElse(throw VariantError("--route search needs a length bound; pass --max-length N")),
        timeout, count)
    if count then throw VariantError("--count needs --route search")
    val total = bound.map(n => (1 to n).map(k => BigInt(a.letters.length).pow(k)).sum)
    val candidates = words(a.letters).take(maxWords).takeWhile(w => bound.forall(w.length <= _))
    val found =
      try candidates.find(w => violates(relation, a.accepts(w), b.accepts(w)))
      catch case e: VariantError => // for instance a table without a default that does not list a value
        println(s"UNSUPPORTED: ${e.getMessage}")
        return 1
    found match
      case Some(w) =>
        System.err.println(s"counterexample: ${show(w)} (shortest; accepted by the first program: " +
          s"${a.accepts(w)}, by the second: ${b.accepts(w)})")
        println("REFUTED")
        return 2
      case None if total.exists(_ <= maxWords) =>
        System.err.println(s"checked every word: ${total.get}")
        println("PROVED")
        return 0
      case None =>
    def verdict(route: Option[String], left: String, lo: String, right: String, ro: String, direct: Option[raspv.crasp.LustreProperty]) =
      def call(route: String) = Cli.VerifyArgs("crasp", relation, left, Some(right), timeout, route, outputRule = lo,
        otherOutputRule = ro, kind2 = kind2, eldarica = eldarica, z3 = z3)
      val chosen = route.getOrElse {
        Cli.chcUnreadable(call(DefaultRoute)) match
          case Some(reason) => onlyKind2(reason); "kind2"
          case None         => System.err.println(s"route: $DefaultRoute"); DefaultRoute
      }
      Cli.verifyCrasp(call(chosen), direct = direct).code
    val both = try Some((a.direct(), b.direct())) catch case _: VariantError => None // told below
    both match
      case Some((x, y)) if (x.races ++ y.races).nonEmpty =>
        if route.isEmpty then onlyKind2("a letter can be its own closest match (select_closest)")
        else if !route.contains("kind2") then
          println("UNSUPPORTED: a letter can be its own closest match (select_closest); for words of every length only --route kind2 reads this")
          return 1
        def bounded(d: Direct, p: Loaded): (Direct, String) = bound match
          case Some(n) if !p.maxLength.exists(_ <= n) =>
            val r = ToCrasp.restrict(d.crasp, p.output, n)
            (d.copy(crasp = r), r.boolRules.last.name)
          case _ => (d, p.output)
        val ((l, lo), (r, ro)) = (bounded(x, a), bounded(y, b))
        return verdict(Some("kind2"), "", lo, "", ro, Some(Direct.compare(l, lo, r, ro, raspv.crasp.Comparison.of(relation))))
      case _ =>
    val dir = Files.createTempDirectory("raspv-rasp-")
    try
      def write(p: Loaded, name: String): (String, String) =
        val file = dir.resolve(name)
        val (c, out) = bound match
          case Some(n) if !p.maxLength.exists(_ <= n) =>
            val r = ToCrasp.restrict(p.crasp(), p.output, n)
            (r, r.boolRules.last.name)
          case _ => (p.crasp(), p.output)
        Files.writeString(file, ToCrasp.show(c))
        (file.toString, out)
      val ((l, lo), (r, ro)) =
        try (write(a, "left.crasp"), write(b, "right.crasp"))
        catch case e: VariantError =>
          // The words tried above show no difference, but there is no translation for all lengths.
          println(s"UNSUPPORTED: ${e.getMessage}")
          return 1
      verdict(route, l, lo, r, ro, None)
    finally
      Files.list(dir).forEach(f => Files.delete(f))
      Files.delete(dir)

  private def search(a: Loaded, b: Loaded, relation: String, n: Int, timeout: Int, count: Boolean): Int =
    val letters = a.letters.toVector
    val r =
      try Search.run(() => a.machine(letters, n), () => b.machine(letters, n), letters, n, violates(relation, _, _), count, timeout)
      catch case _: OutOfMemoryError => throw VariantError(s"the states of words of up to $n letters do not fit in memory; " +
        "pass a smaller --max-length or a larger Java heap (JAVA_TOOL_OPTIONS=-Xmx12g)")
    System.err.println(s"checked every word of at most ${r.complete} letters (${r.states} stored states)")
    for ws <- r.counts do
      for ((bad, all), k) <- ws.zipWithIndex if bad > 0 do System.err.println(s"length ${k + 1}: $bad of $all words are counterexamples")
      System.err.println(s"counterexamples: ${ws.map(_._1).sum} of ${ws.map(_._2).sum} words")
    r.counterexample match
      case Some(w) =>
        // Confirmed by the plain interpreters.
        val (x, y) = (a.accepts(w), b.accepts(w))
        if !violates(relation, x, y) then throw IllegalStateException(s"the search and the interpreter disagree on ${show(w)}")
        System.err.println(s"counterexample: ${show(w)} (${if r.shortest then "shortest; " else ""}accepted by the first program: $x, by the second: $y)")
        println("REFUTED")
        2
      case None if r.complete == n => println("PROVED"); 0
      case None => println("UNKNOWN"); 3
