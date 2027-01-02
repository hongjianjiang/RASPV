package raspv

import java.io.{OutputStream, PrintStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.boundary, boundary.break
import raspv.brasp.Drivers
import raspv.crasp.{Chc, ChcError, CompileError, Comparison, LustreProperty, Parser, Properties, PyOrdering, Transformer}
import raspv.util.{Json, Proc, PyRandom, TimeoutExpired}

/** The `raspv` command line: learning, synthesis, evaluation, translation,
  * compilation and verification for B-RASP and C-RASP. The learners,
  * evaluators and the B-RASP compiler live in the brasp and crasp sbt
  * projects and run in JVMs of their own; the C-RASP translations (Lustre,
  * Horn clauses, transformer weights) and the solver drivers run here. */
object Cli:
  val Languages = List("brasp", "crasp")
  val CircuitRoutes = List("direct-support", "direct-realizable", "one-variable", "one-variable-shared",
    "one-variable-realizable")
  val LtlfRoutes = List("aalta", "lydia", "lisa", "black")
  val NusmvRoutes = List("nusmv-bdd", "nusmv-bmc")
  val NusmvCircuitRoutes = List("nusmv-circuit-bdd", "nusmv-circuit-kind")
  val BraspRoutes: List[String] = "circuit" :: CircuitRoutes ++ LtlfRoutes ++ NusmvRoutes ++ NusmvCircuitRoutes
  val DraspRouteHelp: String = "how the check is decided: kind2 (default): Lustre -> Kind2; chc: Horn clauses -> " +
    "Eldarica and Z3 (Spacer) in parallel, first answer wins; eldarica, z3: Horn clauses, one solver; kind2-ts: the " +
    "transition system of the Horn clauses as a Lustre node -> Kind2"
  val CraspRoutes = List("kind2", "kind2-ts", "chc", "eldarica", "z3")
  def craspRouteHelp(default: String): String =
    def name(route: String) = if route == default then s"$route (default)" else route
    s"${name("kind2")}: Lustre -> Kind2; kind2-ts: the Horn-clause transition system as one " +
      s"Lustre node -> Kind2; ${name("chc")}: Horn clauses -> Eldarica and Z3 (Spacer) in parallel, first answer wins; " +
      "eldarica / z3: Horn clauses -> that solver only"
  val CraspRouteHelp = craspRouteHelp("kind2")
  /** brasp.synthesis.VerificationModel exit code: the bad language contains the empty word. */
  val EmptyWordCounterexample = 2

  /** The repository: -Draspv.root (set by the rasp script), RASPV_ROOT, or the
    * nearest folder above this jar that holds brasp/ and crasp/. */
  lazy val Root: Path =
    sys.props.get("raspv.root").orElse(sys.env.get("RASPV_ROOT")).map(p => Path.of(p).toAbsolutePath.normalize)
      .getOrElse {
        val start =
          try Path.of(Cli.getClass.getProtectionDomain.getCodeSource.getLocation.toURI).toAbsolutePath
          catch case _: Exception => Path.of("").toAbsolutePath
        Iterator.iterate(start)(_.getParent).takeWhile(_ != null)
          .find(p => Files.isRegularFile(p.resolve("brasp/build.sbt")) && Files.isDirectory(p.resolve("crasp")))
          .getOrElse(Path.of("").toAbsolutePath)
      }

  /** Where verdicts and diagnostics go; synthesis silences its verify calls. */
  final class Out(val out: PrintStream, val err: PrintStream):
    def println(s: String): Unit = { out.println(s); out.flush() }
    def eprint(s: String): Unit = { err.print(s); err.flush() }
    def eprintln(s: String): Unit = { err.println(s); err.flush() }
  object Out:
    val std = Out(System.out, System.err)
    lazy val quiet: Out =
      val nul = PrintStream(OutputStream.nullOutputStream())
      Out(nul, nul)

  // -- argument parsing --------------------------------------------------------

  /** argparse's `Path(value).expanduser().resolve()`. */
  def absolute(value: String): String =
    val home = sys.props("user.home")
    val expanded =
      if value == "~" then home
      else if value.startsWith("~/") then home + value.substring(1)
      else value
    def real(p: Path): Path =
      try p.toRealPath()
      catch case _: java.io.IOException =>
        val parent = p.getParent
        if parent == null then p else real(parent).resolve(p.getFileName)
    real(Path.of(expanded).toAbsolutePath.normalize).toString

  def int(value: String): Any = value.strip.toInt
  def nonnegative(value: String): Any =
    val n = value.strip.toInt
    if n < 0 then throw Args.TypeError("must be nonnegative")
    n
  def positive(value: String): Any =
    val n = nonnegative(value).asInstanceOf[Int]
    if n == 0 then throw Args.TypeError("must be positive")
    n

  def parser(): Args.Parser =
    val p = Args.Parser("raspv", "B-RASP and C-RASP learning and verification")
    p.subcommands("action")
    for name <- List("build", "test") do
      val cmd = p.command(name, s"$name one or both Scala projects")
      cmd.positional("language", choices = Languages :+ "all", optional = true, default = "all")
    for language <- Languages do
      val lang = p.command(language, s"${language.toUpperCase} tools")
      lang.subcommands("operation")
      val learn = lang.command("learn", "learn from +,word / -,word samples")
      learn.option("--data", required = true, typeName = "absolute", conv = absolute)
      learn.option("--alphabet", "comma-separated symbols", required = true)
      learn.option("--out", required = true, typeName = "absolute", conv = absolute)
      learn.option("--seed", default = 0, typeName = "int", conv = int)
      learn.option("--iters", default = 20000, typeName = "nonnegative", conv = nonnegative)
      learn.option("--restarts", default = 4, typeName = "positive", conv = positive)
      if language == "brasp" then
        learn.option("--slots", default = 6, typeName = "positive", conv = positive)
        learn.option("--depth", default = 2, typeName = "nonnegative", conv = nonnegative)
        learn.flag("--tokens")
        learn.option("--threads", "parallel sample scoring (default 1; the result does not depend on it)",
          default = 1, typeName = "positive", conv = positive)
        learn.switch("--balanced", true, "weight errors by class size during search (default: on)")
      else
        learn.option("--bools", "auxiliary Boolean rules, excluding Out", default = 4, typeName = "nonnegative",
          conv = nonnegative)
        learn.option("--counts", default = 3, typeName = "nonnegative", conv = nonnegative)
        learn.flag("--allow-past-recursion", "allow rules that depend on themselves at an earlier position " +
          "through #<; such programs have no fixed-depth transformer")
      val synth = lang.command("synthesize", "learn, verify against a reference, add the counterexample to " +
        "the data, and repeat until PROVED")
      synth.option("--data", "initial +,word / -,word samples", required = true, typeName = "absolute", conv = absolute)
      synth.option("--alphabet", "comma-separated single-character symbols", required = true)
      synth.option("--reference", "program defining the target language", required = true, typeName = "absolute",
        conv = absolute)
      synth.option("--out", "final learned program", required = true, typeName = "absolute", conv = absolute)
      synth.option("--rounds", "maximum learn-verify rounds (default 10)", default = 10, typeName = "positive",
        conv = positive)
      synth.option("--log", "write one JSON line per round to this file", typeName = "absolute", conv = absolute)
      synth.option("--seed", default = 0, typeName = "int", conv = int)
      synth.option("--iters", default = 20000, typeName = "nonnegative", conv = nonnegative)
      synth.option("--restarts", default = 4, typeName = "positive", conv = positive)
      synth.option("--timeout", "seconds per verification call", default = 120, typeName = "positive", conv = positive)
      synth.option("--unknown-retries", "after an UNKNOWN verification, learn again with a new seed at most " +
        "this many times before giving up (default 2; 0 stops at the first UNKNOWN)", default = 2,
        typeName = "nonnegative", conv = nonnegative)
      synth.flag("--no-counterexamples", "ablation: never add a counterexample to the samples, so that every " +
        "round only changes the seed (reseed-only baseline for the synthesis loop)")
      if language == "brasp" then
        synth.option("--slots", default = 6, typeName = "positive", conv = positive)
        synth.option("--depth", default = 2, typeName = "nonnegative", conv = nonnegative)
        synth.switch("--balanced", true)
        synth.option("--threads", default = 1, typeName = "positive", conv = positive)
        synth.flag("--nonempty", "ignore the empty word when verifying")
      else
        synth.option("--bools", default = 4, typeName = "nonnegative", conv = nonnegative)
        synth.option("--counts", default = 3, typeName = "nonnegative", conv = nonnegative)
        synth.option("--route", CraspRouteHelp, default = "kind2", choices = CraspRoutes)
        synth.flag("--allow-past-recursion", "allow rules that depend on themselves at an earlier position " +
          "through #<; such programs have no fixed-depth transformer")
      val evaluate = lang.command("eval", "evaluate a concrete word")
      evaluate.positional("input", typeName = "absolute", conv = absolute)
      evaluate.positional("word", "quote the empty word as \"\"")
      val score = lang.command("score", "accuracy of a program on a +,word / -,word dataset")
      score.positional("input", typeName = "absolute", conv = absolute)
      score.positional("data", typeName = "absolute", conv = absolute)
      score.flag("--json", "print a JSON summary instead of text")
      val translate = lang.command("translate", "translate to LTL (B-RASP), Lustre (C-RASP), D-RASP or RASP")
      translate.positional("input", typeName = "absolute", conv = absolute)
      val native = if language == "brasp" then "ltl" else "lustre"
      translate.option("--to", s"$native (default) or drasp: a D-RASP program (Huang et al. 2026), compared with " +
        "the evaluator; or tracr: a RASP program in Python for Tracr", default = native,
        choices = List(native, "drasp", "tracr"))
      translate.option("--out", "with --to drasp: also write the program as JSON to this file", typeName = "absolute",
        conv = absolute)
      translate.option("--max-length", "with --to drasp: the longest input word; the program has one more " +
        "position, for BOS (default 300)", default = 300, typeName = "positive", conv = positive)
      translate.option("--check-length", "with --to drasp: compare on every word up to this length, or up to " +
        "the longest length with at most --max-words words (default 8)", default = 8, typeName = "nonnegative",
        conv = nonnegative)
      translate.option("--max-words", s"with --to drasp: compare on at most this many short words (default " +
        s"$MaxCheckWords)", default = MaxCheckWords, typeName = "positive", conv = positive)
      translate.option("--random-words", "with --to drasp: also compare on this many random longer words up to " +
        "--max-length (default 50)", default = 50, typeName = "nonnegative", conv = nonnegative)
      translate.option("--seed", default = 0, typeName = "int", conv = int)
      translate.option("--precision", "with --to drasp: compare both in exact arithmetic and with every aggregate " +
        "and element-wise output rounded down to a multiple of 2^-p (default 1)", default = 1,
        typeName = "nonnegative", conv = nonnegative)
      translate.switch("--check", true, "with --to drasp: compare with the evaluator (default: on)")
      translate.flag("--json", "with --to drasp: print a JSON summary (sizes and verdict) instead of the program")
      val own = language == "crasp"
      val compile = lang.command("compile", (if own then "compile to softmax-transformer weights (Yang and Chiang " +
        "construction, or Tracr)" else "compile to transformer weights with Tracr") +
        " and check them against the evaluator")
      compile.positional("input", typeName = "absolute", conv = absolute)
      compile.option("--backend", if own then "yang-chiang (default): weights for words of every length; tracr: " +
        "RASP -> Tracr, for words up to --max-length" else "tracr (default): RASP -> Tracr, for words up to --max-length",
        default = if own then "yang-chiang" else "tracr", choices = if own then List("yang-chiang", "tracr") else List("tracr"))
      compile.option("--out", "write the weights to this .npz file", typeName = "absolute", conv = absolute)
      if own then compile.option("--output-rule", default = "Out")
      compile.option("--check-length", "compare with the evaluator on every word up to this length (default 8)",
        default = 8, typeName = "nonnegative", conv = nonnegative)
      compile.option("--random-words", "also compare on this many random longer words (default 50)",
        default = 50, typeName = "nonnegative", conv = nonnegative)
      compile.option("--max-length", if own then "maximum length of the random words (default 300); with --backend " +
        s"tracr: of every word the transformer reads (default $TracrLength)"
        else s"longest word the transformer reads (default $TracrLength)", typeName = "positive", conv = positive)
      compile.option("--seed", default = 0, typeName = "int", conv = int)
      compile.option("--python", "Python with Tracr installed (default: TRACR_PYTHON, then python3)")
      if own then
        for command <- List(evaluate, score, translate) do command.option("--output-rule", default = "Out")
      val verify = lang.command("verify", "verify a property using ABC or Kind2")
      val relations = if language == "brasp" then List("empty", "equivalent", "subset")
        else List("check", "equivalent", "subset", "disjoint")
      verify.positional("relation", choices = relations)
      verify.positional("input", "left-hand program", typeName = "absolute", conv = absolute)
      verify.positional("other", "right-hand program for a binary relation", typeName = "absolute", conv = absolute,
        optional = true)
      verify.option("--timeout", "seconds, excluding automatic build", default = 120, typeName = "positive",
        conv = positive)
      if language == "brasp" then
        verify.option("--abc", "ABC executable (default: ABC_BIN, workspace abc/abc, or PATH)", default = defaultAbc)
        verify.flag("--nonempty", "compare nonempty words only (default: the empty word, accepted or rejected " +
          "at BOS, is part of the language)")
        verify.option("--route", "circuit (default): B-RASP -> 2LTL -> direct circuit -> ABC; " +
          "direct-*/one-variable*: other circuit encodings -> ABC; aalta/lydia/lisa/black: one-variable LTLf -> " +
          "LTLf solver; nusmv-bdd/nusmv-bmc: one-variable LTL -> NuSMV; nusmv-circuit-bdd/-kind: direct circuit " +
          "-> NuSMV BDD / k-induction", default = "circuit", choices = BraspRoutes)
      else
        verify.option("--output-rule", default = "Out")
        verify.option("--other-output-rule", default = "Out")
        verify.option("--config", "Kind2 TOML configuration", typeName = "absolute", conv = absolute)
        verify.option("--kind2", "Kind2 executable; overrides --config (default: KIND2_BIN, workspace " +
          "kind2/bin/kind2, or PATH)")
        verify.option("--route", CraspRouteHelp, default = "kind2", choices = CraspRoutes)
        verify.option("--eldarica", "Eldarica executable (default: ELDARICA_BIN, workspace eldarica/eld, or PATH)")
        verify.option("--z3", "Z3 executable for the chc and z3 routes (default: Z3_BIN or PATH)")
    raspv.variants.VariantCli.options(p)
    val drasp = p.command("drasp", "D-RASP tools")
    drasp.subcommands("operation")
    val draspEval = drasp.command("eval", "evaluate a D-RASP program (JSON, from translate --to drasp --out)")
    draspEval.positional("input", typeName = "absolute", conv = absolute)
    draspEval.positional("word", "quote the empty word as \"\"; symbols are single characters, or separated " +
      "by spaces")
    draspEval.option("--precision", "round every aggregate and element-wise output down to a multiple of 2^-p " +
      "(default: exact)", typeName = "nonnegative", conv = nonnegative)
    draspEval.flag("--logits", "for a program with a next-symbol or symbol output: print the allowed symbols or the " +
      "output, and the logits, at every position")
    val draspSymbols = drasp.command("symbols", "translate the rules Out_x of a .crasp or .brasp program, one for each " +
      "output symbol x, into a D-RASP program that outputs the symbol whose rule holds")
    draspSymbols.positional("input", typeName = "absolute", conv = absolute)
    draspSymbols.option("--out", "write the program to this file instead of printing it", typeName = "absolute", conv = absolute)
    draspSymbols.option("--max-length", "the longest word of a program that reads pos (default 300)", default = 300,
      typeName = "positive", conv = positive)
    val draspGenerate = drasp.command("generate", "run a D-RASP program with a symbol output on its own output: append " +
      "the output at the last letter to the word, and repeat while it is a letter")
    draspGenerate.positional("input", typeName = "absolute", conv = absolute)
    draspGenerate.positional("word", "the word to start from, as for eval")
    draspGenerate.option("--steps", "at most this many symbols (default 1000)", default = 1000, typeName = "positive",
      conv = positive)
    val draspShow = drasp.command("show", "print a D-RASP program (JSON) as D-RASP code")
    draspShow.positional("input", typeName = "absolute", conv = absolute)
    val draspTranslate = drasp.command("translate", "translate a D-RASP program without pos into C-RASP: without " +
      "selectors under the rounded semantics (Huang et al., Theorem 2.1), with selectors on symbols in exact arithmetic")
    draspTranslate.positional("input", typeName = "absolute", conv = absolute)
    draspTranslate.option("--to", "crasp (the only target)", default = "crasp", choices = List("crasp"))
    draspTranslate.option("--precision", "the precision p of the rounded semantics (default 0; exact arithmetic " +
      "for a program with a next-symbol output)", typeName = "nonnegative", conv = nonnegative)
    draspTranslate.flag("--exact", "translate in exact arithmetic, without rounding (the default for a program with " +
      "a next-symbol output)")
    draspTranslate.option("--out", "write the C-RASP program to this file instead of printing it",
      typeName = "absolute", conv = absolute)
    val draspCompare = drasp.command("compare", "compare a D-RASP program with a B-RASP, C-RASP or D-RASP reference " +
      "on every short word and on random longer words")
    draspCompare.positional("input", typeName = "absolute", conv = absolute)
    draspCompare.positional("reference", "a .brasp or .crasp file, or a D-RASP program (JSON)", typeName = "absolute",
      conv = absolute)
    draspCompare.option("--output-rule", "the output rule of a C-RASP reference (default Out)", default = "Out")
    draspCompare.option("--check-length", "compare on every word up to this length, or up to the largest length " +
      "with at most --max-words words (default 10)", default = 10, typeName = "nonnegative", conv = nonnegative)
    draspCompare.option("--max-words", s"at most this many short words (default $MaxCheckWords)",
      default = MaxCheckWords, typeName = "positive", conv = positive)
    draspCompare.option("--random-words", "also compare on this many random longer words (default 100)",
      default = 100, typeName = "nonnegative", conv = nonnegative)
    draspCompare.option("--max-length", "the longest random word (default 150)", default = 150,
      typeName = "positive", conv = positive)
    draspCompare.option("--seed", "the seed of the random words (default 1)", default = 1, typeName = "int",
      conv = (s: String) => s.toInt)
    draspCompare.option("--precision", "run the D-RASP program at this precision (default: exact)",
      typeName = "nonnegative", conv = nonnegative)
    val draspCompile = drasp.command("compile", "compile a D-RASP program into transformer weights and compare the " +
      "transformer with the D-RASP interpreter")
    draspCompile.positional("input", typeName = "absolute", conv = absolute)
    draspCompile.option("--out", "write the weights to this .npz file", typeName = "absolute", conv = absolute)
    draspCompile.option("--check-length", "compare on every word up to this length, or up to the largest length " +
      "with at most --max-words words (default 8)", default = 8, typeName = "nonnegative", conv = nonnegative)
    draspCompile.option("--max-words", s"at most this many short words (default $MaxCompileWords)",
      default = MaxCompileWords, typeName = "positive", conv = positive)
    draspCompile.option("--random-words", "also compare on this many random longer words (default 50)",
      default = 50, typeName = "nonnegative", conv = nonnegative)
    draspCompile.option("--max-length", "the longest word that the transformer reads (default 10); a program that " +
      "reads pos needs one more position than that", default = 10, typeName = "positive", conv = positive)
    draspCompile.option("--seed", default = 0, typeName = "int", conv = int)
    val draspVerify = drasp.command("verify", "verify a D-RASP program with Kind2 on nonempty words of every length, " +
      "against a C-RASP, B-RASP or D-RASP reference or alone, encoding the D-RASP program itself in Lustre (exact arithmetic; " +
      "pos is unbounded)")
    draspVerify.positional("relation", "empty (the program accepts no nonempty word) and universal (it accepts every " +
      "nonempty word) take no reference; equivalent, subset (only words of the reference) and disjoint take one; the " +
      "empty word is never checked; for programs with a symbol output: outputs (the output of the reference at every " +
      "position) and generates (from the first position that the reference checks, on words whose letters are the outputs " +
      "of the reference)", choices = DraspAlone ++ List("equivalent", "subset", "disjoint") ++ DraspSequences)
    draspVerify.positional("input", "the D-RASP program (JSON)", typeName = "absolute", conv = absolute)
    draspVerify.positional("reference", "a .crasp or .brasp file or a D-RASP program (JSON); not with empty and universal",
      typeName = "absolute", conv = absolute, optional = true)
    draspVerify.option("--output-rule", "the output rule of a C-RASP reference (default Out); outputs and generates " +
      "read the rules Out_x for every output symbol x, Check and Valid", default = "Out")
    draspVerify.option("--max-length", "with outputs and generates: only run both programs on every word up to this length; " +
      "BOUNDED if they agree", typeName = "positive", conv = positive)
    draspVerify.option("--timeout", "seconds", default = 120, typeName = "positive", conv = positive)
    draspVerify.option("--route", DraspRouteHelp, default = "kind2", choices = CraspRoutes)
    draspVerify.option("--eldarica", "Eldarica executable (default: ELDARICA_BIN, workspace eldarica/eld, or PATH)")
    draspVerify.option("--z3", "Z3 executable for the Horn-clause routes (default: Z3_BIN or PATH)")
    draspVerify.option("--kind2", "Kind2 executable (default: KIND2_BIN, workspace kind2/bin/kind2, or PATH)")
    draspVerify.option("--lustre", "also write what the solver reads to this file (Lustre, or SMT-LIB for the " +
      "Horn-clause routes)", typeName = "absolute",
      conv = absolute)
    /** Without defaults, so that drasp synthesize knows which ones were given; draspConfig has them. */
    def draspLearnOptions(cmd: Args.Parser): Unit =
      cmd.option("--seed", default = 0, typeName = "int", conv = int)
      cmd.option("--iters", "annealing steps per restart (default 20000)", typeName = "nonnegative",
        conv = nonnegative)
      cmd.option("--restarts", "annealing restarts (default 4)", typeName = "positive", conv = positive)
      cmd.option("--heads1", "layer-1 heads (default 2)", typeName = "nonnegative", conv = nonnegative)
      cmd.option("--features", "threshold units between the layers (default 3)",
        typeName = "nonnegative", conv = nonnegative)
      cmd.option("--heads2", "layer-2 heads (default 2)", typeName = "nonnegative", conv = nonnegative)
      cmd.option("--outputs", "threshold units in the output conjunction (default 2)",
        typeName = "positive", conv = positive)
      cmd.option("--range", "weights and logits (in units of log 2) range over [-r, r] (default 2)",
        typeName = "positive", conv = positive)
    val draspLearn = drasp.command("learn", "learn a two-layer D-RASP program with power-of-two attention weights " +
      "from +,word / -,word samples (simulated annealing, exact scoring)")
    draspLearn.option("--data", required = true, typeName = "absolute", conv = absolute)
    draspLearn.option("--alphabet", "comma-separated single-character symbols", required = true)
    draspLearn.option("--out", "the learned program (JSON)", required = true, typeName = "absolute", conv = absolute)
    draspLearnOptions(draspLearn)
    val draspSynth = drasp.command("synthesize", "learn a D-RASP program, verify it against a C-RASP or D-RASP " +
      "reference with drasp verify, add the counterexample to the data, and repeat until PROVED")
    draspSynth.option("--data", "initial +,word / -,word samples", required = true, typeName = "absolute",
      conv = absolute)
    draspSynth.option("--alphabet", "comma-separated single-character symbols", required = true)
    draspSynth.option("--reference", "C-RASP or D-RASP (JSON) program defining the target language", required = true,
      typeName = "absolute", conv = absolute)
    draspSynth.option("--out", "final learned program (JSON)", required = true, typeName = "absolute", conv = absolute)
    draspSynth.option("--rounds", "maximum learn-verify rounds (default 10)", default = 10, typeName = "positive",
      conv = positive)
    draspSynth.option("--log", "write one JSON line per round to this file", typeName = "absolute", conv = absolute)
    draspSynth.option("--timeout", "seconds per verification call", default = 120, typeName = "positive",
      conv = positive)
    draspSynth.option("--unknown-retries", "after an UNKNOWN verification, learn again with a new seed at most " +
      "this many times (default 2)", default = 2, typeName = "nonnegative", conv = nonnegative)
    draspSynth.option("--fallback", "comma-separated routes of drasp verify (kind2-ts, chc, eldarica, z3) that check " +
      "a program in this order while the verdict is UNKNOWN, --timeout seconds each (default: none)")
    draspSynth.switch("--search", default = true, "before the solvers, look for a short counterexample by running the program and the " +
      "reference on short words, shortest first (default); --log says which counterexamples it found (verify_route)")
    draspSynth.option("--search-steps", "the search: stop after this many letters read in all " +
      s"(default $DraspSearchSteps)", default = DraspSearchSteps, typeName = "positive", conv = positive)
    draspSynth.option("--eldarica", "Eldarica executable (default: ELDARICA_BIN, workspace eldarica/eld, or PATH)")
    draspSynth.option("--z3", "Z3 executable (default: Z3_BIN or PATH)")
    draspSynth.option("--kind2", "Kind2 executable (default: KIND2_BIN, workspace kind2/bin/kind2, or PATH)")
    draspSynth.option("--learner", "growing (default): a search over facts such as counts and earlier letters, as in " +
      "rasp synthesize, whose programs have as many layers as needed, and with further stages where it finds no program " +
      "that fits (it reads --seed, not the other learner options, and takes at most 26 symbols); bottom-up: the same " +
      "without the further stages; template: simulated annealing over a two-layer program, as in drasp learn",
      choices = List("growing", "bottom-up", "template"))
    draspSynth.option("--more-words", "after a counterexample, add up to this many more short words on which the program is " +
      "wrong (default 40 with --learner growing, else 0)", typeName = "nonnegative", conv = nonnegative)
    draspLearnOptions(draspSynth)
    p

  def defaultAbc: String =
    val local = Root.resolve("abc/abc")
    sys.env.getOrElse("ABC_BIN", if Files.isRegularFile(local) then local.toString else "abc")

  // -- builds ------------------------------------------------------------------

  private def suffix(name: String): String =
    val i = name.lastIndexOf('.')
    if i <= 0 || i == name.length - 1 then "" else name.substring(i)

  /** (relative path, mtime ns, size) of every build input of an sbt project. */
  def sourceStamp(project: Path): List[(String, Long, Long)] =
    val files = mutable.ArrayBuffer(project.resolve("build.sbt"))
    for (folder, suffixes) <- List(("src/main", Set(".scala", ".java")), ("project", Set(".sbt", ".scala", ".properties"))) do
      val dir = project.resolve(folder)
      if Files.isDirectory(dir) then
        val walk = Files.walk(dir)
        try
          files ++= walk.iterator.asScala.filter { f =>
            Files.isRegularFile(f) && suffixes.contains(suffix(f.getFileName.toString)) &&
              !project.relativize(f).iterator.asScala.exists(_.toString == "target")
          }
        finally walk.close()
    def parts(f: Path) = project.relativize(f).iterator.asScala.map(_.toString).toList
    given Ordering[List[String]] = Ordering.Implicits.seqOrdering(using PyOrdering)
    files.toList.sortBy(parts).map { f =>
      (project.relativize(f).toString, Files.getLastModifiedTime(f).to(TimeUnit.NANOSECONDS), Files.size(f))
    }

  private def stampJson(stamp: List[(String, Long, Long)]): Json =
    Json.Arr(stamp.map((p, m, s) => Json.Arr(List(Json.str(p), Json.num(m), Json.num(s)))))

  /** Run an sbt command whose output goes to `out.err`; returns the exit code
    * and, with keepStdout, the captured stdout instead of echoing it. */
  private def runToErr(command: List[String], cwd: Path, out: Out, keepStdout: Boolean): (Int, String) =
    val pb = ProcessBuilder(command.asJava).directory(cwd.toFile).redirectInput(ProcessBuilder.Redirect.INHERIT)
    val p = pb.start()
    val captured = StringBuilder()
    def pump(in: java.io.InputStream, keep: Boolean): Thread =
      val t = Thread { () =>
        val reader = java.io.BufferedReader(java.io.InputStreamReader(in, UTF_8))
        var line = reader.readLine()
        while line != null do
          if keep then captured.synchronized(captured.append(line).append('\n'))
          else out.eprintln(line)
          line = reader.readLine()
      }
      t.setDaemon(true); t.start(); t
    val threads = List(pump(p.getInputStream, keepStdout), pump(p.getErrorStream, false))
    val hook = Thread(() => Proc.killTree(p))
    Runtime.getRuntime.addShutdownHook(hook)
    try
      val code = p.waitFor()
      threads.foreach(_.join())
      (code, captured.toString)
    finally try Runtime.getRuntime.removeShutdownHook(hook) catch case _: IllegalStateException => ()

  /** The runtime classpath of brasp or crasp, cached until a build input changes. */
  def classpath(language: String, force: Boolean = false, out: Out = Out.std): String =
    val project = Root.resolve(language)
    val cache = project.resolve("target/rasp-cli-classpath.json")
    val stamp = sourceStamp(project)
    def exists(cp: String) = cp.split(java.io.File.pathSeparator).forall(x => Files.exists(Path.of(x)))
    val cached =
      if force || !Files.exists(cache) then None
      else
        val stored = Json.parse(Files.readString(cache))
        val cp = stored("classpath").str
        Option.when(stored("stamp") == Json.parse(Json.dumps(stampJson(stamp))) && exists(cp))(cp)
    cached.getOrElse {
      val (code, stdout) = runToErr(List("sbt", "-batch", "-no-colors", "compile", "export Runtime / fullClasspath"),
        project, out, keepStdout = true)
      out.eprint(stdout)
      if code != 0 then throw RuntimeException(s"$language build failed (exit $code)")
      val candidates = stdout.linesIterator.map(_.strip.stripPrefix("[info] "))
        .filter(l => l.startsWith("/") && exists(l)).toList
      if candidates.isEmpty then throw RuntimeException("sbt did not return a runtime classpath")
      val cp = candidates.last
      Files.createDirectories(cache.getParent)
      Files.writeString(cache, Json.dumps(Json.obj("stamp" -> stampJson(stamp), "classpath" -> Json.str(cp))))
      cp
    }

  /** The java launcher for the brasp/crasp JVMs (-Draspv.java overrides it in tests). */
  def javaBin: String = sys.props.getOrElse("raspv.java", "java")

  def jvm(language: String, main: String, args: Seq[Any], out: Out = Out.std, stack: String = "16m"): List[String] =
    List(javaBin, s"-Xss$stack", "-cp", classpath(language, out = out), main) ++ args.map(_.toString)

  /** The brasp assembly jar used by the baseline drivers; rebuilt when any source is newer. */
  def braspJar(out: Out = Out.std): Path =
    val project = Root.resolve("brasp")
    val jar = project.resolve("target/scala-3.5.1/brasp-verification.jar")
    val newest = sourceStamp(project).map(_._2).max
    if !Files.isRegularFile(jar) || Files.getLastModifiedTime(jar).to(TimeUnit.NANOSECONDS) < newest then
      val (code, _) = runToErr(List("sbt", "-batch", "-no-colors", "assembly"), project, out, keepStdout = false)
      if code != 0 then throw RuntimeException("brasp assembly failed")
    jar

  // -- learning and scoring ------------------------------------------------------

  final case class LearnArgs(language: String, data: String, alphabet: String, out: String, seed: Int, iters: Int,
      restarts: Int, slots: Int = 6, depth: Int = 2, tokens: Boolean = false, threads: Int = 1,
      balanced: Boolean = true, bools: Int = 4, counts: Int = 3, allowPastRecursion: Boolean = false)

  def learnCommand(a: LearnArgs, out: Out = Out.std): List[String] =
    if a.language == "brasp" then
      val options = mutable.ArrayBuffer.empty[String]
      for (name, value) <- List("data" -> a.data, "alphabet" -> a.alphabet, "out" -> a.out, "seed" -> a.seed,
          "iters" -> a.iters, "restarts" -> a.restarts, "slots" -> a.slots, "depth" -> a.depth) do
        options ++= List("--" + name, value.toString)
      if a.threads != 1 then options ++= List("--threads", a.threads.toString)
      if a.tokens then options += "--tokens"
      if !a.balanced then options += "--no-balanced"
      jvm("brasp", "brasp.synthesis.RunSynthesis", options.toList, out)
    else
      jvm("crasp", "cli.DatasetLearning", List(a.data, a.alphabet, a.out, a.seed, a.iters, a.restarts, a.bools,
        a.counts) ++ (if a.allowPastRecursion then List("--allow-past-recursion") else Nil), out)

  /** Python's str.splitlines. */
  def splitlines(text: String): List[String] =
    if text.isEmpty then Nil
    else
      val parts = text.split("\r\n|[\n\r\u000b\u000c\u001c\u001d\u001e\u0085  ]", -1).toList
      if parts.last.isEmpty then parts.init else parts

  /** +,word / -,word lines (the learners' format) as (word, label). */
  def readDataset(path: String): List[(String, Boolean)] =
    splitlines(Files.readString(Path.of(path))).zipWithIndex.flatMap { (raw, i) =>
      val line = raw.strip
      if line.isEmpty then None
      else if !(line.startsWith("+,") || line.startsWith("-,")) then
        throw IllegalArgumentException(s"$path:${i + 1}: expected +,word or -,word")
      else Some((line.substring(2).strip, line.head == '+'))
    }

  /** Accuracy overall and per length bucket (powers of two). */
  def summarizeScores(rows: List[(String, Boolean)], predictions: List[Boolean]): Json =
    if rows.length != predictions.length then
      throw RuntimeException(s"evaluator returned ${predictions.length} answers for ${rows.length} words")
    val buckets = mutable.LinkedHashMap.empty[String, (Int, Int)]
    for ((word, label), predicted) <- rows.zip(predictions) do
      val n = word.codePointCount(0, word.length)
      val bits = 32 - Integer.numberOfLeadingZeros(n)
      val key = if n == 0 then "0" else s"${1 << (bits - 1)}-${(1 << bits) - 1}"
      val (total, correct) = buckets.getOrElse(key, (0, 0))
      buckets(key) = (total + 1, correct + (if predicted == label then 1 else 0))
    val correct = buckets.values.map(_._2).sum
    val order = buckets.keys.toList.sortBy(_.split("-")(0).toInt)
    Json.obj(
      "words" -> Json.num(rows.length.toLong),
      "correct" -> Json.num(correct.toLong),
      "accuracy" -> Json.num(if rows.nonEmpty then correct.toDouble / rows.length else 1.0),
      "false_positives" -> Json.num(rows.zip(predictions).count { case ((_, y), p) => p && !y }.toLong),
      "false_negatives" -> Json.num(rows.zip(predictions).count { case ((_, y), p) => y && !p }.toLong),
      "by_length" -> Json.Obj(scala.collection.immutable.ListMap.from(order.map { k =>
        k -> Json.obj("words" -> Json.num(buckets(k)._1.toLong),
          "accuracy" -> Json.num(buckets(k)._2.toDouble / buckets(k)._1))
      })))

  /** Python's f"{x:.nf}": the exact binary value rounded half to even. */
  def fixed(x: Double, digits: Int): String =
    java.math.BigDecimal(x).setScale(digits, java.math.RoundingMode.HALF_EVEN).toPlainString

  private def withWordsFile[A](words: Seq[String])(body: Path => A): A =
    val file = Files.createTempFile("tmp", ".txt")
    try
      Files.writeString(file, words.map(_ + "\n").mkString)
      body(file)
    finally Files.deleteIfExists(file)

  def scoreDataset(language: String, input: String, data: String, outputRule: String, asJson: Boolean): Int =
    val rows = readDataset(data)
    val result = withWordsFile(rows.map(_._1)) { words =>
      val command =
        if language == "brasp" then jvm("brasp", "brasp.synthesis.EvaluateWords", List(input, words))
        else jvm("crasp", "cli.EvaluateWords", List(input, outputRule, words))
      Proc.run(command, cwd = Some(Root.resolve(language)), stderrToParent = true)
    }
    if result.code != 0 then throw RuntimeException(s"evaluator failed (exit ${result.code})")
    val answers = result.stdout.split("\\s+").filter(_.nonEmpty).toList
    if answers.exists(a => a != "true" && a != "false") then
      throw RuntimeException("evaluator printed something other than true/false")
    val summary = summarizeScores(rows, answers.map(_ == "true"))
    if asJson then println(Json.dumps(summary))
    else
      println(s"accuracy ${fixed(summary("accuracy").num, 4)} (${summary("correct").int}/${summary("words").int}), " +
        s"FP ${summary("false_positives").int}, FN ${summary("false_negatives").int}")
      for (key, bucket) <- summary("by_length").obj do
        println(f"  len $key%9s: ${fixed(bucket("accuracy").num, 4)} (${bucket("words").int})")
    0

  // -- B-RASP verification -----------------------------------------------------

  final case class VerifyArgs(language: String, relation: String, input: String, other: Option[String], timeout: Int,
      route: String, abc: String = "abc", nonempty: Boolean = false, outputRule: String = "Out",
      otherOutputRule: String = "Out", config: Option[String] = None, kind2: Option[String] = None,
      eldarica: Option[String] = None, z3: Option[String] = None, operation: String = "verify")

  /** Exit code and, for REFUTED, the counterexample word when one was decoded. */
  final case class Verdict(code: Int, witness: Option[List[String]] = None)

  private def now(): Double = System.nanoTime() / 1e9

  def classifyAbc(code: Int, text: String): (String, Int) =
    if code != 0 then ("UNKNOWN", 3)
    else if "\\bProperty proved\\b".r.findFirstIn(text).isDefined then ("PROVED", 0)
    else if "(?i)Output \\d+ of miter .* was asserted|counter-example".r.findFirstIn(text).isDefined then ("REFUTED", 2)
    else ("UNKNOWN", 3)

  def runAbc(abc: String, directory: Path, deadline: Double, out: Out): (String, Int) =
    val solved = Proc.run(List(abc, "-c", "read_aiger model.aig; scleanup; dc2; pdr; print_status; write_cex -n cex.txt"),
      Some(math.max(.001, deadline - now())), cwd = Some(directory))
    out.eprint(solved.stdout + solved.stderr)
    classifyAbc(solved.code, solved.stdout + solved.stderr)

  /** Decode ABC's counterexample (write_cex -n) into a word: one frame per
    * position, the symbol index bit-blasted over the inputs (absent inputs are
    * 0), the symbol table in the AIGER comment section. */
  def abcWitness(directory: Path): Option[List[String]] =
    val cex = directory.resolve("cex.txt")
    if !Files.isRegularFile(cex) then return None
    val data = Files.readAllBytes(directory.resolve("model.aig"))
    val marker = "\nc\n".getBytes(UTF_8)
    val at = data.indices.find(i => i + marker.length <= data.length && marker.indices.forall(k => data(i + k) == marker(k)))
    val comment = at.fold(data)(i => data.drop(i + marker.length))
    val text = String(comment.map(b => if b >= 0 then b.toChar else '�'))
    val table = mutable.HashMap.empty[Int, String]
    val entry = "symbol = (\\d+) represents input symbol '(.*)' ".r
    for line <- splitlines(text) do
      entry.findPrefixMatchOf(line).foreach(m => table(m.group(1).toInt) = m.group(2))
    var length: Option[Int] = None
    val bits = mutable.HashMap.empty[Int, Int]
    for line <- splitlines(Files.readString(cex)) do
      "# COUNTEREXAMPLE LENGTH: (\\d+)".r.findPrefixMatchOf(line).foreach(m => length = Some(m.group(1).toInt))
      "pi(\\d+)@(\\d+)=([01])".r.findPrefixMatchOf(line).foreach { m =>
        if m.group(3) == "1" then
          val (bit, frame) = (m.group(1).toInt, m.group(2).toInt)
          bits(frame) = bits.getOrElse(frame, 0) | (1 << bit)
      }
    if length.isEmpty || table.isEmpty then None
    else
      val word = (0 until length.get).map(f => table.get(bits.getOrElse(f, 0))).toList
      if word.contains(None) then None else Some(word.flatten)

  def classifyBaseline(record: Json): (String, Int) =
    record.get("status").filterNot(_.isNull).map(_.str) match
      case Some("empty")                                     => ("PROVED", 0)
      case Some("nonempty")                                  => ("REFUTED", 2)
      case None                                              => ("ERROR", 1)
      case Some(s) if s == "error" || s.startsWith("export") => ("ERROR", 1)
      case _                                                 => ("UNKNOWN", 3)

  /** One of the B-RASP baseline drivers on the bad-language program. */
  def runBaseline(a: VerifyArgs, bad: Path, directory: Path, deadline: Double, out: Out): (String, Int) =
    val remaining = math.max(1.0, deadline - now())
    val jar = braspJar(out)
    val record =
      try
        if a.route == "aalta" then
          Drivers.aalta(bad, jar, Root.resolve("aaltaf/aaltaf"), remaining)
        else if LtlfRoutes.contains(a.route) then
          Drivers.ltlf(bad, a.route, jar, Drivers.DefaultBin, Root.resolve("aaltaf/aaltaf"), remaining)
        else if NusmvCircuitRoutes.contains(a.route) then
          val local = Root.resolve("nusmv/bin/NuSMV")
          val nusmv = if Files.isRegularFile(local) then local else Drivers.nusmvDefault(Root)
          Drivers.nusmvCircuit(bad, a.route.stripPrefix("nusmv-circuit-"), jar, nusmv, remaining)
        else
          val r = Drivers.nusmv(bad, a.route.stripPrefix("nusmv-"), jar, Drivers.nusmvDefault(Root), remaining,
            directory.resolve("artifacts"))
          r("task") = Json.str(Drivers.stem(bad))
          r
      catch
        case e: TimeoutExpired => throw e
        case e: Exception =>
          out.eprintln(s"${e.getClass.getSimpleName}: ${e.getMessage}")
          return ("ERROR", 1)
    record.remove("log") // the circuit driver keeps NuSMV's transcript in a log file, not in the record
    val json = Drivers.json(record)
    out.eprintln(Json.dumps(json))
    json.get("witness").filterNot(_.isNull).map(_.arr.map(_.str)).foreach { w =>
      out.eprintln("witness: " + (if w.isEmpty then "(empty word)" else w.mkString(" ")))
    }
    classifyBaseline(json)

  def verifyBrasp(a: VerifyArgs, out: Out = Out.std): Verdict =
    val deadline = now() + a.timeout
    val usesAbc = a.route == "circuit" || CircuitRoutes.contains(a.route)
    val abc = if usesAbc then Proc.which(a.abc) else None
    if usesAbc && abc.isEmpty then throw RuntimeException("ABC not found; pass --abc /path/to/abc or set ABC_BIN")
    val cp = classpath("brasp", out = out)
    // Every route decides the bad language over NONEMPTY words (acceptance at the
    // last ordinary position), while B-RASP evaluation also accepts or rejects the
    // empty word at BOS: VerificationModel decides the empty word in the JVM that
    // compiles the model, so a difference there is never reported as PROVED.
    val directory = Files.createTempDirectory("raspv-verify-")
    try
      // A fixed relative file name keeps user paths out of ABC's command language.
      val model = directory.resolve("model.aig").toString
      val target = if a.route == "circuit" then model else directory.resolve("bad.brasp").toString
      val compileCmd = List(javaBin, "-Xss16m", "-cp", cp, "brasp.synthesis.VerificationModel", a.relation, a.input,
        a.other.getOrElse("-"), target) ++ (if a.nonempty then List("--nonempty") else Nil)
      val compiled = Proc.run(compileCmd, Some(math.max(.001, deadline - now())), capture = false)
      if compiled.code == EmptyWordCounterexample then
        // Decided by the evaluator: no backend sees the empty word.
        out.eprintln("counterexample: the empty word")
        out.println("REFUTED")
        return Verdict(2, Some(Nil))
      if compiled.code != 0 then return Verdict(1)
      if CircuitRoutes.contains(a.route) then
        val encoded = Proc.run(List(javaBin, "-Xss16m", "-cp", cp, "brasp.CircuitStudy", target, a.route, model),
          Some(math.max(.001, deadline - now())))
        out.eprint(encoded.stdout + encoded.stderr)
        if encoded.code != 0 then return Verdict(1)
      var witness: Option[List[String]] = None
      val (verdict, code) =
        if usesAbc then
          val (v, c) = runAbc(abc.get, directory, deadline, out)
          if c == 2 && a.route == "circuit" then
            abcWitness(directory).foreach { w =>
              witness = Some(w)
              out.eprintln("counterexample: " + (if w.isEmpty then "(empty word)" else w.mkString(" ")))
            }
          (v, c)
        else runBaseline(a, Path.of(target), directory, deadline, out)
      out.println(verdict)
      Verdict(code, witness)
    finally Drivers.deleteTree(directory)

  // -- C-RASP verification -----------------------------------------------------

  def craspLustre(a: VerifyArgs): String =
    if a.relation == "check" then Properties.craspToLustre(Path.of(a.input), a.outputRule)
    else Properties.compareToLustre(Path.of(a.input), a.outputRule, Path.of(a.other.get), a.otherOutputRule,
      Comparison.of(a.relation))

  def craspProperty(a: VerifyArgs): LustreProperty =
    if a.relation == "check" then Properties.check(Parser.parseFile(Path.of(a.input)), a.outputRule)
    else Properties.compare(Parser.parseFile(Path.of(a.input)), a.outputRule, Parser.parseFile(Path.of(a.other.get)),
      a.otherOutputRule, Comparison.of(a.relation))

  /** Kind2's XML answer, read with ElementTree's semantics. */
  object Xml:
    import org.w3c.dom.{Element, Node}
    def parse(text: String): Option[Element] =
      try
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        f.setExpandEntityReferences(false)
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val b = f.newDocumentBuilder()
        b.setErrorHandler(new org.xml.sax.helpers.DefaultHandler {
          override def error(e: org.xml.sax.SAXParseException): Unit = throw e
          override def fatalError(e: org.xml.sax.SAXParseException): Unit = throw e
          override def warning(e: org.xml.sax.SAXParseException): Unit = ()
        })
        Some(b.parse(org.xml.sax.InputSource(java.io.StringReader(text))).getDocumentElement)
      catch case _: Exception => None
    def descendants(e: Element, tag: String): List[Element] =
      val nodes = e.getElementsByTagName(tag)
      (0 until nodes.getLength).map(nodes.item(_).asInstanceOf[Element]).toList
    def children(e: Element, tag: String): List[Element] =
      val nodes = e.getChildNodes
      (0 until nodes.getLength).map(nodes.item).collect { case c: Element if c.getTagName == tag => c }.toList
    /** ElementTree's .text: the character data before the first child element. */
    def text(e: Element): String =
      val sb = StringBuilder()
      val nodes = e.getChildNodes
      var i = 0
      while i < nodes.getLength && nodes.item(i).getNodeType != Node.ELEMENT_NODE do
        val n = nodes.item(i)
        if n.getNodeType == Node.TEXT_NODE || n.getNodeType == Node.CDATA_SECTION_NODE then sb.append(n.getNodeValue)
        i += 1
      sb.toString
    def findtext(e: Element, tag: String): Option[String] = children(e, tag).headOption.map(text)
    def answer(p: Element): String = findtext(p, "Answer").getOrElse("").strip.toLowerCase
    def properties(root: Element): List[Element] =
      descendants(root, "Property").filter(_.getAttribute("isCandidate") != "true")
    def values(stream: Element): List[(Int, Int)] =
      children(stream, "Value").map(v => (v.getAttribute("instant").strip.toInt, text(v).strip.toInt)).sorted

  /** The input stream of Kind2's falsified property as a word (up to EOS). */
  def kind2Witness(text: String, prop: LustreProperty): Option[List[String]] =
    Xml.parse(text).flatMap { root =>
      boundary {
        for p <- Xml.properties(root) if Xml.answer(p) == "falsifiable" do
          for stream <- Xml.descendants(p, "Stream")
              if stream.getAttribute("name") == prop.inputVar && stream.getAttribute("class") == "input" do
            val word = mutable.ArrayBuffer.empty[String]
            val codes = Xml.values(stream).map(_._2).takeWhile(c => c != prop.eos && c != prop.eternity)
            for code <- codes do
              if !prop.alphabetMap.contains(code) then break(None)
              word += prop.alphabetMap(code)
            break(Some(word.toList))
        None
      }
    }

  def classifyKind2(code: Int, text: String): (String, Int) =
    // --exit_code_mode only_errors makes any nonzero exit a backend failure.
    if code != 0 then ("UNKNOWN", 3)
    else Xml.parse(text) match
      case None => ("UNKNOWN", 3)
      case Some(root) =>
        val answers = Xml.properties(root).map(Xml.answer)
        if answers.contains("falsifiable") then ("REFUTED", 2)
        else if answers.nonEmpty && answers.forall(_ == "valid") then ("PROVED", 0)
        else ("UNKNOWN", 3)

  /** Steps Kind2's BMC checked without a counterexample for every undecided
    * property (<TrueFor>k</TrueFor>: every word of length < k was checked).
    * A bounded result, never a proof. */
  def kind2BoundedDepth(text: String): Option[Int] =
    Xml.parse(text).flatMap { root =>
      boundary {
        val depths = mutable.ArrayBuffer.empty[Int]
        for p <- Xml.descendants(root, "Property")
            if p.getAttribute("isCandidate") != "true" && Xml.answer(p) != "valid" do
          val trueFor = Xml.findtext(p, "TrueFor").getOrElse("").strip
          if trueFor.isEmpty || !trueFor.forall(_.isDigit) then break(None)
          depths += trueFor.toInt
        depths.minOption
      }
    }

  /** The word of a falsified property of the kind2-ts node: its input stream S
    * holds one symbol index per instant, up to the violating prefix. */
  def kind2SymbolWitness(text: String, alphabet: IndexedSeq[String]): Option[List[String]] =
    Xml.parse(text).flatMap { root =>
      boundary {
        for p <- Xml.properties(root) if Xml.answer(p) == "falsifiable" do
          for stream <- Xml.descendants(p, "Stream")
              if stream.getAttribute("name") == "S" && stream.getAttribute("class") == "input" do
            val values = Xml.values(stream)
            if values.forall((_, x) => 0 <= x && x < alphabet.length) then break(Some(values.map((_, x) => alphabet(x))))
        None
      }
    }

  def chcExecutable(a: VerifyArgs, solver: String): String =
    if solver == "eldarica" then
      lazy val local = Root.resolve("eldarica/eld")
      a.eldarica.filter(_.nonEmpty).getOrElse(sys.env.getOrElse("ELDARICA_BIN",
        if Files.isRegularFile(local) then local.toString else "eld"))
    else a.z3.filter(_.nonEmpty).getOrElse(sys.env.getOrElse("Z3_BIN", "z3"))

  private def parseOther(a: VerifyArgs) =
    if a.relation != "check" then Some(Parser.parseFile(Path.of(a.other.get))) else None

  /** Why the Horn-clause routes cannot read these programs, for instance a constant that does not fit in 32 bits. */
  def chcUnreadable(a: VerifyArgs): Option[String] =
    try
      Chc.Encoder(Parser.parseFile(Path.of(a.input)), parseOther(a), a.outputRule, a.otherOutputRule).smtlib(a.relation)
      None
    catch case e: IllegalArgumentException => Some(e.getMessage)

  /** Constrained Horn clauses: sat is an inductive invariant of the lockstep
    * product, so PROVED; unsat is REFUTED. */
  def verifyCraspChc(a: VerifyArgs, out: Out = Out.std): Verdict =
    val left = Parser.parseFile(Path.of(a.input))
    val right = parseOther(a)
    val (encoder, clauses) =
      try
        val encoder = Chc.Encoder(left, right, a.outputRule, a.otherOutputRule)
        // Equalities between counters, mined from sample runs and proved inductive
        // with Z3, spare the solvers the hardest part of the invariant.
        val lemmas = Chc.linearLemmas(encoder, Some(chcExecutable(a, "z3")))
        (encoder, encoder.smtlib(a.relation, lemmas))
      catch case e: ChcError => throw RuntimeException(s"outside the Horn-clause encoding: ${e.getMessage}", e)
    val solvers = if a.route == "chc" then List("z3", "eldarica") else List(a.route)
    val commands = solvers.map(s => s -> Chc.solverCommand(s, a.timeout, Some(chcExecutable(a, s))))
    val (solver, solved) = Proc.race(commands, a.timeout + 5.0, clauses, stdout => Chc.classify(stdout) != "UNKNOWN")
    out.eprint(s"$solver:\n" + solved.stdout + solved.stderr)
    val verdict = Chc.classify(solved.stdout)
    val code = verdict match
      case "PROVED"     => 0
      case "REFUTED" => 2
      case _            => 3
    var witness: Option[List[String]] = None
    if code == 2 && a.operation == "verify" then
      // Eldarica's derivation fixes the word; Z3 gives none, so search short words.
      witness = if solver == "eldarica" then Chc.witness(encoder, solved.stdout, a.relation) else None
      if witness.isEmpty then
        witness = Chc.shortestViolation(left, right, a.relation, a.outputRule, a.otherOutputRule, maxLength = 8,
          limit = 100000)
      if witness.isEmpty && solver != "eldarica" then
        try // a longer word: ask Eldarica for the derivation
          val traced = Proc.run(Chc.solverCommand("eldarica", a.timeout, Some(chcExecutable(a, "eldarica"))),
            Some(a.timeout + 5.0), Some(clauses))
          if Chc.classify(traced.stdout) == "REFUTED" then witness = Chc.witness(encoder, traced.stdout, a.relation)
        catch case _: RuntimeException | _: java.io.IOException | _: TimeoutExpired => ()
      witness.foreach(w => out.eprintln("counterexample: " + w.mkString(" ")))
    out.println(verdict)
    Verdict(code, witness)

  /** The `kind2_executable` entry of a Kind2 TOML configuration. */
  def tomlKind2Executable(path: String): Option[String] =
    val entry = """^\s*kind2_executable\s*=\s*(?:"((?:[^"\\]|\\.)*)"|'([^']*)')\s*(?:#.*)?$""".r
    splitlines(Files.readString(Path.of(path))).collectFirst { case entry(d, s) =>
      if d != null then d.replace("\\\"", "\"").replace("\\\\", "\\") else s
    }

  /** direct: the property for Kind2, if the programs are not in the files of a. */
  def verifyCrasp(a: VerifyArgs, out: Out = Out.std, direct: Option[LustreProperty] = None): Verdict =
    if a.route != "kind2" && a.route != "kind2-ts" then return verifyCraspChc(a, out)
    val configured = a.config.flatMap(tomlKind2Executable)
    val local = Root.resolve("kind2/bin/kind2")
    val default = if Files.isRegularFile(local) then local.toString else "kind2"
    val executable = Proc.which(a.kind2.filter(_.nonEmpty).orElse(configured.filter(_.nonEmpty))
      .getOrElse(sys.env.getOrElse("KIND2_BIN", default)))
      .getOrElse(throw RuntimeException("Kind2 not found; pass --kind2 /path/to/kind2, --config FILE, or set KIND2_BIN"))
    var encoder: Chc.Encoder = null
    val lustre =
      if a.route == "kind2-ts" then
        try
          encoder = Chc.Encoder(Parser.parseFile(Path.of(a.input)), parseOther(a), a.outputRule, a.otherOutputRule)
          Chc.lustre(encoder, a.relation, Chc.linearLemmas(encoder, Some(chcExecutable(a, "z3"))))
        catch case e: ChcError => throw RuntimeException(s"outside the transition-system encoding: ${e.getMessage}", e)
      else direct.fold(craspLustre(a))(p => raspv.lustre.Printer.program(p.lustre))
    val solved = Proc.run(List(executable, "-xml", "--exit_code_mode", "only_errors", "--timeout", a.timeout.toString),
      Some(a.timeout + 2.0), Some(lustre))
    // Preserve raw diagnostics and counterexamples on stderr.
    out.eprint(solved.stdout + solved.stderr)
    val (verdict, code) = classifyKind2(solved.code, solved.stdout)
    var witness: Option[List[String]] = None
    if code == 2 && a.operation == "verify" then
      witness =
        try
          if a.route == "kind2-ts" then kind2SymbolWitness(solved.stdout, encoder.alphabet)
          else kind2Witness(solved.stdout, direct.getOrElse(craspProperty(a)))
        catch case _: Exception => None // decoding is best effort; the verdict stands
      witness.foreach(w => out.eprintln("counterexample: " + (if w.isEmpty then "(empty word)" else w.mkString(" "))))
    val depth = if verdict == "UNKNOWN" then kind2BoundedDepth(solved.stdout) else None
    depth.filter(_ != 0).foreach(d => out.eprintln(s"bounded: no counterexample on words of length < $d (not a proof)"))
    out.println(verdict)
    Verdict(code, witness)

  // -- compilation ---------------------------------------------------------------

  private def pyList(xs: Seq[Int]): String = xs.mkString("[", ", ", "]")

  /** Compile a C-RASP program into a softmax transformer and check it against
    * the Scala evaluator: 0 when they agree on every checked word, 2 on a
    * disagreement (the word is printed), 1 when the program is outside the
    * compiled fragment. */
  def compileCrasp(input: String, outFile: Option[String], outputRule: String, checkLength: Int, randomWords: Int,
      maxLength: Int, seed: Int): Int =
    val program = Parser.parseFile(Path.of(input))
    val model =
      try Transformer.compile(program, outputRule)
      catch case e: CompileError =>
        System.err.println(s"cannot compile: ${e.getMessage}")
        println("UNSUPPORTED")
        return 1
    val periods = model.periods.map(_._1).sorted
    System.err.println(s"transformer: d_model ${model.dModel}, ${model.blocks.length} blocks, ${model.heads.sum} " +
      s"attention heads (${model.relativeOffsetHeads} with a relative position bias), FFN widths " +
      s"${pyList(model.ffnHidden)}, periodic encodings ${if periods.isEmpty then "none" else pyList(periods)}, " +
      s"${model.parameters} parameters")
    outFile.foreach { f =>
      val path = Path.of(f)
      Option(path.getParent).foreach(Files.createDirectories(_))
      model.save(path)
      System.err.println(s"saved $f")
    }
    val alphabet = program.alphabet.toVector.sorted(using PyOrdering)
    val words = mutable.ArrayBuffer.empty[String]
    for n <- 0 to checkLength do
      var level = List("")
      for _ <- 0 until n do level = for w <- level; s <- alphabet.toList yield w + s
      words ++= level
    val rng = PyRandom(seed)
    val longest = math.max(checkLength + 1, maxLength)
    for _ <- 0 until randomWords do
      val n = rng.randint(checkLength + 1, longest)
      words += (0 until n).map(_ => rng.choice(alphabet)).mkString
    val result = withWordsFile(words.toList) { file =>
      Proc.run(jvm("crasp", "cli.EvaluateWords", List(input, outputRule, file)), cwd = Some(Root.resolve("crasp")),
        stderrToParent = true)
    }
    val answers = result.stdout.split("\\s+").filter(_.nonEmpty).toList
    if result.code != 0 || answers.length != words.length || answers.exists(a => a != "true" && a != "false") then
      throw RuntimeException("the C-RASP evaluator failed")
    val disagreement = words.zip(answers).find((word, answer) => model.accepts(word.map(_.toString)) != (answer == "true"))
    for (word, answer) <- disagreement do
      System.err.println(s"disagreement on ${if word.isEmpty then "(empty word)" else word}: evaluator $answer")
      println("DISAGREES")
    if disagreement.isDefined then return 2
    System.err.println(s"agrees with the evaluator on all ${words.length - randomWords} words up to length " +
      s"$checkLength and $randomWords random words up to length $longest")
    println("AGREES")
    0

  // -- Tracr ---------------------------------------------------------------------

  /** Tracr's transformers read words up to a fixed length and grow with it. */
  val TracrLength = 10
  private val MaxTracrWords = 10000

  private def tracrProgram(language: String, input: String, outputRule: String): raspv.tracr.Program =
    if language == "brasp" then raspv.tracr.FromBrasp.translate(raspv.brasp.Brasp.parse(Files.readString(Path.of(input))))
    else raspv.tracr.FromCrasp.translate(Parser.parseFile(Path.of(input)), outputRule)

  /** Translate a program into RASP, compile it into a transformer with Tracr
    * (Lindner et al. 2023) and check the transformer against the language's
    * evaluator. Exit codes as for compileCrasp. */
  def compileTracr(language: String, input: String, outputRule: String, outFile: Option[String],
      python: Option[String], checkLength: Int, randomWords: Int, maxLength: Int, seed: Int): Int =
    import raspv.tracr.{Backend, Unsupported}
    val program =
      try tracrProgram(language, input, outputRule)
      catch case e: Unsupported =>
        System.err.println(s"cannot compile: ${e.getMessage}")
        println("UNSUPPORTED")
        return 1
    val executable = Backend.python(python)
    val (words, length) = checkWords(program.alphabet, checkLength, maxLength, MaxTracrWords, randomWords, seed)
    val (sizes, answers) = Backend.compile(Root, executable, program, maxLength, outFile, words)
    System.err.println(s"transformer: d_model ${sizes.width}, ${sizes.layers} layers of ${sizes.heads} attention " +
      s"head${if sizes.heads == 1 then "" else "s"}, key size ${sizes.keySize}, FFN width ${sizes.mlp}, " +
      s"${sizes.parameters} parameters, for words up to length $maxLength; compiled by Tracr in ${sizes.seconds} s")
    outFile.foreach(f => System.err.println(s"saved $f"))
    val expected = evaluateWords(language, input, outputRule, program.alphabet, words)
    val wrong = words.indices.filter(k => answers(k) != expected(k))
    if wrong.isEmpty then
      System.err.println(s"agrees with the evaluator on all ${words.length - randomWords} words up to length $length " +
        s"and $randomWords random words up to length $maxLength")
      println("AGREES")
      0
    else
      val w = words(wrong.head)
      System.err.println(s"disagreement on ${wrong.length} of ${words.length} words, first " +
        s"${if w.isEmpty then "(empty word)" else showWord(program.alphabet, w)}: evaluator ${expected(wrong.head)}")
      println("DISAGREES")
      2

  // -- D-RASP --------------------------------------------------------------------

  /** By default, at most this many words are checked exhaustively (shorter ones first). */
  val MaxCheckWords = 100000

  final case class DraspArgs(language: String, input: String, outputRule: String, out: Option[String],
      maxLength: Int, checkLength: Int, maxWords: Int, randomWords: Int, seed: Int, precision: Int, check: Boolean,
      json: Boolean)

  /** Translate a B-RASP or C-RASP program into D-RASP (Huang et al. 2026) and
    * compare the D-RASP interpreter, in exact arithmetic and at the given
    * precision, with the language's evaluator: 0 when they agree on every
    * checked word (or without a check), 2 on a disagreement (the word is
    * printed), 1 when the program is outside the translated fragment. The
    * program goes to stdout (text, or a JSON summary with --json), the summary
    * and the verdict to stderr. */
  def translateDrasp(a: DraspArgs): Int =
    import raspv.drasp.{Codec, FromBrasp, FromCrasp, Interpreter, Program, Render, Unsupported}
    val path = Path.of(a.input)
    val positions = a.maxLength + 1
    def summary(fields: (String, Json)*): Unit =
      if a.json then println(Json.dumps(Json.obj((("input" -> Json.str(a.input)) +: fields)*)))
    val (translate, alphabet) =
      if a.language == "brasp" then
        val source = raspv.brasp.Brasp.parse(Files.readString(path))
        ((t: Int) => FromBrasp.translate(source, t), source.alphabet)
      else
        val source = Parser.parseFile(path)
        ((t: Int) => FromCrasp.translate(source, a.outputRule, t), source.alphabet.toList.sorted(using PyOrdering))
    val program =
      try translate(positions)
      catch case e: Unsupported =>
        System.err.println(s"cannot translate: ${e.getMessage}")
        System.err.println("UNSUPPORTED")
        summary("verdict" -> Json.str("UNSUPPORTED"), "reason" -> Json.str(e.getMessage))
        return 1
    val st = Program.stats(program)
    // The width is affine in the number T of positions: perT * T + fixed.
    val perT = Program.stats(translate(positions + 1)).width - st.width
    val fixed = st.width - perT * positions
    val sizes = List("operations" -> Json.num(st.operations.toLong), "selects" -> Json.num(st.selects.toLong),
      "aggregates" -> Json.num(st.aggregates.toLong), "element_wise" -> Json.num(st.elementWise.toLong),
      "layers" -> Json.num(st.layers.toLong), "width" -> Json.num(st.width.toLong),
      "width_per_position" -> Json.num(perT.toLong), "width_fixed" -> Json.num(fixed.toLong),
      "largest" -> Json.num(st.largest.toLong), "uses_pos" -> Json.Bool(st.usesPos),
      "positions" -> Json.num(positions.toLong))
    if !a.json then print(Render.program(program))
    a.out.foreach { f =>
      val target = Path.of(f)
      Option(target.getParent).foreach(Files.createDirectories(_))
      Files.writeString(target, Codec.write(program))
      System.err.println(s"saved $f")
    }
    System.err.println(s"D-RASP: ${Program.count(st.operations, "operation")} (${st.selects} select, " +
      s"${st.aggregates} aggregate, " +
      s"${st.elementWise} element_wise_op), ${st.layers} attention layer${if st.layers == 1 then "" else "s"}, " +
      s"width ${st.width}${if perT == 0 then "" else s" ($perT T + $fixed with T = $positions positions)"}" +
      s"${if st.usesPos then "" else ", no positional variable"}")
    if !a.check then
      summary(("verdict" -> Json.str("UNCHECKED")) :: sizes*)
      return 0
    val (words, length) = checkWords(alphabet, a.checkLength, a.maxLength, a.maxWords, a.randomWords, a.seed)
    val lines = words.map(showWord(alphabet, _))
    val answers = evaluateWords(a.language, a.input, a.outputRule, alphabet, words)
    val disagreement = words.iterator.zip(answers.iterator).flatMap { (w, answer) =>
      val expected = answer
      List(None, Some(a.precision)).find(q => Interpreter.accepts(program, w, q) != expected)
        .map(q => (w, expected, q))
    }.nextOption()
    val checked = List("words" -> Json.num(words.length.toLong), "check_length" -> Json.num(length.toLong),
      "random_words" -> Json.num(a.randomWords.toLong), "max_length" -> Json.num(a.maxLength.toLong),
      "max_words" -> Json.num(a.maxWords.toLong),
      "precision" -> Json.num(a.precision.toLong))
    disagreement match
      case Some((w, expected, q)) =>
        val shown = if w.isEmpty then "(empty word)" else lines(words.indexOf(w))
        val how = q.fold("in exact arithmetic")(p => s"at precision $p")
        System.err.println(s"disagreement on $shown $how: evaluator $expected")
        System.err.println("DISAGREES")
        summary((("verdict" -> Json.str("DISAGREES")) :: ("word" -> Json.str(lines(words.indexOf(w)))) :: sizes ++
          checked)*)
        2
      case None =>
        System.err.println(s"agrees with the evaluator on all ${words.length - a.randomWords} words up to length " +
          s"$length and ${a.randomWords} random words up to length ${a.maxLength}, in exact arithmetic and at " +
          s"precision ${a.precision}")
        System.err.println("AGREES")
        summary((("verdict" -> Json.str("AGREES")) :: sizes ++ checked)*)
        0

  /** Every word up to the check length (fewer if there are more than maxWords), then random longer words up
    * to maxLength, and the length up to which every word is there. */
  private def checkWords(alphabet: List[String], checkLength: Int, maxLength: Int, maxWords: Int, randomWords: Int,
      seed: Int): (Vector[Vector[String]], Int) =
    var length = math.min(checkLength, maxLength)
    def total(n: Int): Long = (0 to n).map(k => BigInt(alphabet.length).pow(k)).sum.min(Long.MaxValue).toLong
    while length > 0 && total(length) > maxWords do length -= 1
    if length < math.min(checkLength, maxLength) then
      System.err.println(s"checking every word up to length $length only (${alphabet.length} symbols)")
    val words = mutable.ArrayBuffer.empty[Vector[String]]
    for n <- 0 to length do
      var level = List(Vector.empty[String])
      for _ <- 0 until n do level = for w <- level; s <- alphabet yield w :+ s
      words ++= level
    val rng = PyRandom(seed)
    val shortest = math.min(length + 1, maxLength)
    for _ <- 0 until randomWords do
      val n = rng.randint(shortest, maxLength)
      words += Vector.fill(n)(rng.choice(alphabet.toIndexedSeq))
    (words.toVector, length)

  private def showWord(alphabet: List[String], w: Seq[String]): String =
    if alphabet.exists(_.length != 1) then w.mkString(" ") else w.mkString

  /** The verdicts of a B-RASP or C-RASP program on words, from the language's evaluator. */
  private def evaluateWords(language: String, input: String, outputRule: String, alphabet: List[String],
      words: Seq[Vector[String]]): List[Boolean] =
    val tokens = alphabet.exists(_.length != 1)
    val result = withWordsFile(words.map(showWord(alphabet, _)).toList) { file =>
      // The evaluators parse and evaluate recursively; the largest verification
      // instances nest expressions tens of thousands of levels deep.
      val command =
        if language == "brasp" then
          jvm("brasp", "brasp.synthesis.EvaluateWords", List(input, file) ++ (if tokens then List("--tokens") else Nil),
            stack = "1g")
        else jvm("crasp", "cli.EvaluateWords", List(input, outputRule, file), stack = "1g")
      Proc.run(command, cwd = Some(Root.resolve(language)), stderrToParent = true)
    }
    val answers = result.stdout.split("\\s+").filter(_.nonEmpty).toList
    if result.code != 0 || answers.length != words.length || answers.exists(x => x != "true" && x != "false") then
      throw RuntimeException(s"the ${if language == "brasp" then "B-RASP" else "C-RASP"} evaluator failed")
    answers.map(_ == "true")

  private def readWord(word: String): Vector[String] =
    if word.isEmpty then Vector.empty
    else if word.exists(_.isWhitespace) then word.trim.split("\\s+").toVector
    else word.codePoints().toArray.toVector.map(cp => String(Character.toChars(cp)))

  /** The allowed symbols and the logits at every position of a run of a next-symbol program. */
  private def showLogits(run: raspv.drasp.Interpreter.Run): Unit =
    val p = run.program
    val nx = p.next.get
    val symbols = p.alphabet :+ nx.end
    for i <- 0 until run.length do
      val at = if i == 0 then "BOS" else s"$i ${run.letter(i)}"
      val logits = symbols.map(s => s"$s ${raspv.drasp.Rat.show(run.logit(i, nx.column(s)))}").mkString(", ")
      println(s"$at: may be followed by {${run.allowed(i).mkString(", ")}}; logits $logits")

  /** Evaluate a D-RASP program from its JSON on one word: prints true or false. A word written as runs,
    * such as "a^1000000 d a", is decided at the ends of its runs (Runs), for next-symbol programs of one layer. */
  def draspEval(input: String, word: String, precision: Option[Int], logits: Boolean = false): Int =
    val program = raspv.drasp.Codec.read(Files.readString(Path.of(input)))
    if word.contains('^') then
      if precision.isDefined then
        System.err.println("a word given as runs is decided in exact arithmetic only")
        return 1
      val runs = word.trim.split("\\s+").toList.map { part =>
        part.split('^') match
          case Array(x)    => (x, BigInt(1))
          case Array(x, m) => (x, BigInt(m))
          case _           => throw IllegalArgumentException(s"not a run: $part")
      }
      try
        val v = raspv.drasp.Runs.decide(program, runs)
        v.rejectedAt.foreach((i, s) => System.err.println(s"$s may not come at position $i (of ${v.length})"))
        println(v.accepts)
        return 0
      catch
        case e: raspv.drasp.Unsupported =>
          System.err.println(s"UNSUPPORTED: ${e.getMessage}")
          return 1
    val run = raspv.drasp.Interpreter.run(program, readWord(word), precision)
    if program.symbols.isDefined then
      if logits then
        for i <- 0 until run.length do
          println(s"${if i == 0 then "BOS" else s"$i ${run.letter(i)}"}: ${run.symbol(i).getOrElse("-")}; logits " +
            run.symbolLogits(i).map((x, l) => s"$x ${raspv.drasp.Rat.show(l)}").mkString(", "))
      // The outputs at the letters; "-" where the largest logit is not unique.
      println((1 until run.length).map(i => run.symbol(i).getOrElse("-")).mkString(" "))
      return 0
    if logits && program.next.isDefined then showLogits(run)
    println(run.accepts)
    0

  /** The program that defines the target language of drasp verify and drasp synthesize. */
  enum DraspReference:
    case Crasp(program: raspv.crasp.CRASP, outputRule: String)
    case Drasp(program: raspv.drasp.Program)
    /** A B-RASP program, encoded by its direct circuit (brasp.CircuitStudy), which shares no code with the
      * translation of B-RASP to D-RASP. */
    case Brasp(program: raspv.brasp.Brasp.Program, text: String)
    /** Accepts every word: the program alone is checked (empty, universal). */
    case All(letters: Set[String])

    def alphabet: Set[String] = this match
      case All(letters) => letters
      case Crasp(p, _) => p.alphabet
      case Drasp(p)    => p.alphabet.toSet
      case Brasp(p, _) => p.alphabet.toSet

    def accepts(word: List[String]): Boolean = this match
      case All(_)         => true
      case Crasp(p, rule) => raspv.crasp.Evaluator(p).accepts(word, rule)
      case Drasp(p)       => raspv.drasp.Interpreter.accepts(widened(p, word.length), word.toVector)
      case Brasp(p, _)    => raspv.brasp.Brasp.accepts(p, word.toVector)

    /** Its Lustre nodes, for the letter codes m; the main node is left_MainFun. */
    def nodes(m: Map[String, Int]): List[raspv.lustre.Node] = this match
      case All(_) =>
        import raspv.lustre.{BoolLiteral, Equation, LustreType, Node, Parameter}
        List(Node("left_" + Properties.MainFun, inputs = List(Parameter(Properties.InVar, LustreType.Int)),
          outputs = List(Parameter("Out", LustreType.Bool)), equations = List(Equation("Out", BoolLiteral(true)))))
      case Crasp(p, rule) => raspv.lustre.Lustre.renameNodes(raspv.crasp.ToLustre.translate(p, Properties.MainFun,
        Properties.InVar, rule, Some(m)), "left_" + _).nodes
      case Drasp(p) => List(raspv.drasp.DraspLustre.translate(p, Properties.MainFun, Properties.InVar, "Out", m).node
        .copy(name = "left_" + Properties.MainFun))
      case Brasp(p, text) =>
        List(raspv.brasp.CircuitLustre.node(DraspReference.circuit(text), "left_" + Properties.MainFun,
          Properties.InVar, "Out", p.alphabet, m))

  object DraspReference:
    private val circuits = scala.collection.concurrent.TrieMap.empty[String, Array[Byte]]

    /** The direct circuit of a B-RASP program (AIGER), kept for further checks against the same program. */
    private[raspv] def circuit(text: String): Array[Byte] = circuits.getOrElseUpdate(text, {
      val directory = Files.createTempDirectory("raspv-circuit-")
      try
        val source = directory.resolve("reference.brasp")
        val model = directory.resolve("reference.aig")
        Files.writeString(source, text)
        val done = Proc.run(List(javaBin, "-Xss16m", "-cp", classpath("brasp"), "brasp.CircuitStudy", source.toString,
          "direct-realizable", model.toString))
        if done.code != 0 || !Files.isRegularFile(model) then
          throw raspv.drasp.DraspLustre.Unsupported("the circuit of the B-RASP program: " +
            (done.stderr + done.stdout).linesIterator.find(_.contains("rror")).getOrElse(s"exit code ${done.code}"))
        Files.readAllBytes(model)
      finally Drivers.deleteTree(directory)
    })

    /** A B-RASP program if the file ends in .brasp, a D-RASP program if it is JSON, else a C-RASP program. */
    def read(file: String, outputRule: String = "Out"): DraspReference =
      val text = Files.readString(Path.of(file))
      if file.endsWith(".brasp") then Brasp(raspv.brasp.Brasp.parse(text), text)
      else if isDraspJson(text) then Drasp(raspv.drasp.Codec.read(text)) else Crasp(Parser.parseFile(Path.of(file)), outputRule)

  private def isDraspJson(text: String): Boolean = text.stripLeading.startsWith("{")

  /** The program with enough positions for a word of this length. The Lustre encoding reads pos as unbounded, so a
    * counterexample may be longer than the program's own bound. */
  private def widened(p: raspv.drasp.Program, length: Int): raspv.drasp.Program =
    if p.positions > length then p else raspv.drasp.Program.withPositions(p, length + 1)

  /** The relations of drasp verify that take no reference. */
  val DraspAlone: List[String] = List("empty", "universal")

  /** What the interpreters say about a counterexample. */
  private def onCounterexample(d: Boolean, r: Boolean, ref: DraspReference): String =
    def verb(x: Boolean) = if x then "accepts" else "rejects"
    s"on it, the D-RASP interpreter ${verb(d)}" + (ref match
      case DraspReference.All(_) => ""
      case _                     => s" and the reference ${verb(r)}")

  /** Kind2 on the lockstep product of a C-RASP, B-RASP or D-RASP reference and the D-RASP program's own Lustre encoding
    * (DraspLustre), on nonempty words; empty and universal compare with a reference that accepts every word: 0 PROVED, 2 REFUTED (with a counterexample, checked with both evaluators), 3 UNKNOWN,
    * 1 UNSUPPORTED. */
  def draspVerify(relation: String, input: String, reference: Option[String], outputRule: String, timeout: Int,
      kind2: Option[String], lustreOut: Option[String], solvers: DraspSolvers = DraspSolvers()): Int =
    val program = raspv.drasp.Codec.read(Files.readString(Path.of(input)))
    val ref = reference.fold(DraspReference.All(program.alphabet.toSet))(DraspReference.read(_, outputRule))
    val v = draspVerifyProgram(relation, program, ref, timeout, kind2, lustreOut, Out.std, solvers)
    v.code

  /** The reference and the D-RASP program in lockstep, with the relation as the property of the comparison node. */
  def draspProduct(relation: String, left: List[raspv.lustre.Node], node: raspv.lustre.Node, m: Map[String, Int],
      alphabet: Set[String]): raspv.lustre.Program =
    import raspv.lustre.Variable
    val right = node.copy(name = "right_" + Properties.MainFun)
    // The word is the whole input stream: every instant holds a letter (no end-of-stream codes), so the
    // invariants that Kind2 needs hold in every state.
    import raspv.lustre.{BinaryOp, BinaryOperator as LOp, Check, Equation, IntLiteral, LustreType, Node, Parameter,
      Require, Application, Not}
    val in = Variable(Properties.InVar)
    val isLetter = alphabet.toList.sorted(using PyOrdering).map(a => BinaryOp(LOp.Eq, in, IntLiteral(m(a))))
      .reduce[raspv.lustre.Expr](BinaryOp(LOp.Or, _, _))
    val o1 = Variable(Properties.OutVar1)
    val o2 = Variable(Properties.OutVar2)
    val holds = Comparison.of(relation) match
      case Comparison.Equal    => BinaryOp(LOp.Eq, o1, o2)
      case Comparison.Subset   => BinaryOp(LOp.Or, Not(o2), o1) // o1 is the reference, o2 the program
      case Comparison.Disjoint => BinaryOp(LOp.Or, Not(o1), Not(o2))
    val compare = Node(Properties.CompareNode, List(Parameter(Properties.InVar, LustreType.Int)), Nil,
      List(Parameter(Properties.OutVar1, LustreType.Bool), Parameter(Properties.OutVar2, LustreType.Bool),
        Parameter(Properties.CheckVar, LustreType.Bool)),
      List(Require(isLetter)),
      List(Equation(Properties.OutVar1, Application("left_" + Properties.MainFun, List(in))),
        Equation(Properties.OutVar2, Application(right.name, List(in))),
        Equation(Properties.CheckVar, holds)),
      List(Check(Properties.CheckVar)))
    raspv.lustre.Program(left ++ List(right, compare))

  /** The route of drasp verify (or "search": only the search for short counterexamples) and, for the Horn-clause routes, the executables, whether to look for short
    * counterexamples before the solvers start, and whether to add mined lemmas to the clauses. The search takes at most 5 s, or,
    * with searchSteps, reads at most this many letters in all. */
  final case class DraspSolvers(route: String = "kind2", eldarica: Option[String] = None, z3: Option[String] = None,
      search: Boolean = !sys.env.get("RASPV_CHC_SEARCH").contains("0"),
      lemmas: Boolean = !sys.env.get("RASPV_CHC_LEMMAS").contains("0"), searchSteps: Option[Int] = None):
    def executable(solver: String): String =
      chcExecutable(VerifyArgs("crasp", "equivalent", "", None, 0, route, eldarica = eldarica, z3 = z3), solver)

  /** The lockstep product of drasp verify, translated from Lustre to a transition system over few state variables
    * (raspv.lustre.Horn), as Horn clauses for Eldarica and Z3 or as a Lustre node for Kind2. */
  private[raspv] def draspHorn(product: raspv.lustre.Program, letters: Set[String], codes: Map[String, Int], timeout: Int,
      kind2: Option[String], textOut: Option[String], out: Out, solvers: DraspSolvers, confirm: List[String] => Unit): Verdict =
    import raspv.lustre.{Horn, HornError}
    val alphabet = letters.toVector.sorted(using PyOrdering)
    val horn =
      try Horn(product, Properties.CompareNode, alphabet.map(codes), timeout)
      catch
      case e: HornError =>
        out.err.println(s"outside the Horn-clause encoding: ${e.getMessage}")
        out.out.println("UNSUPPORTED")
        return Verdict(1)
      case e: raspv.lustre.HornTimeout =>
        out.err.println(e.getMessage)
        out.out.println("UNKNOWN")
        return Verdict(3)
    out.err.println(s"transition system: ${horn.state.length} state variables, " +
      s"${if horn.nonlinear then "nonlinear" else "linear"} integer arithmetic")
    if horn.trivial then out.err.println("property: simplified to true by the translation")
    // Short counterexamples are found by running the system, before any solver starts.
    var witness: Option[List[String]] =
      if !solvers.search then None
      else horn.shortestViolation(maxStates = 50000, seconds = 5.0, maxSteps = solvers.searchSteps).map(_.map(alphabet))
    val (solver, verdict) =
      if witness.isDefined then ("search", "REFUTED")
      else if solvers.route == "search" then ("search", "UNKNOWN")
      else if solvers.route == "kind2-ts" then
        val text = horn.lustre()
        textOut.foreach(f => Files.writeString(Path.of(f), text))
        val solved = Proc.run(List(kind2Executable(kind2), "-xml", "--exit_code_mode", "only_errors", "--timeout",
          timeout.toString), Some(timeout + 2.0), Some(text))
        out.err.print(solved.stdout + solved.stderr)
        ("kind2", classifyKind2(solved.code, solved.stdout)._1)
      else
        val z3 = solvers.executable("z3")
        val lemmas =
          if !solvers.lemmas || Proc.which(z3).isEmpty then Nil
          else Chc.inductiveEqualities(horn.state, horn.step,
            Chc.randomWords(alphabet.indices).flatMap(horn.integerStates), z3)
        val text = horn.smtlib(lemmas)
        textOut.foreach(f => Files.writeString(Path.of(f), text))
        val names = if solvers.route == "chc" then List("z3", "eldarica") else List(solvers.route)
        val commands = names.map(s => s -> Chc.solverCommand(s, timeout, Some(solvers.executable(s))))
        val (solver, solved) = Proc.race(commands, timeout + 5.0, text, stdout => Chc.classify(stdout) != "UNKNOWN")
        out.err.print(solved.stdout + solved.stderr)
        (solver, Chc.classify(solved.stdout))
    out.err.println(s"solver: $solver")
    if verdict == "REFUTED" then
      if witness.isEmpty then witness = horn.shortestViolation().map(_.map(alphabet))
      witness match
        case None => out.err.println("no counterexample among the short words")
        case Some(w) =>
          out.err.println("counterexample: " + w.mkString(" "))
          confirm(w)
    out.out.println(verdict)
    Verdict(verdict match { case "PROVED" => 0; case "REFUTED" => 2; case _ => 3 }, witness)

  private def kind2Executable(kind2: Option[String]): String =
    lazy val local = Root.resolve("kind2/bin/kind2")
    Proc.which(kind2.filter(_.nonEmpty).getOrElse(sys.env.getOrElse("KIND2_BIN",
      if Files.isRegularFile(local) then local.toString else "kind2")))
      .getOrElse(throw RuntimeException("Kind2 not found; pass --kind2 /path/to/kind2 or set KIND2_BIN"))

  /** drasp verify on a parsed program and reference: the verdict code (0 PROVED, 2 REFUTED, 3 UNKNOWN, 1
    * UNSUPPORTED or an error) and, for REFUTED, the counterexample that Kind2 gave. */
  def draspVerifyProgram(relation: String, program: raspv.drasp.Program, ref: DraspReference, timeout: Int,
      kind2: Option[String], lustreOut: Option[String], out: Out,
      solvers: DraspSolvers = DraspSolvers()): Verdict =
    import raspv.drasp.{DraspLustre, Interpreter}
    import raspv.lustre.{Printer, Variable}
    if ref.alphabet != program.alphabet.toSet then
      out.err.println(s"the alphabets differ: {${program.alphabet.mkString(", ")}} and " +
        s"{${ref.alphabet.toList.sorted(using PyOrdering).mkString(", ")}}")
      return Verdict(1)
    val m = raspv.crasp.ToLustre.alphabetMap(ref.alphabet ++ Set(Properties.EndOfStream, Properties.Eternity))
    val encoding =
      try DraspLustre.translate(program, Properties.MainFun, Properties.InVar, "Out", m)
      catch case e: DraspLustre.Unsupported =>
        out.err.println(s"outside the Lustre encoding of D-RASP: ${e.getMessage}")
        out.out.println("UNSUPPORTED")
        return Verdict(1)
    val left =
      try ref.nodes(m)
      catch case e: DraspLustre.Unsupported =>
        out.err.println(s"the reference is outside the Lustre encoding${if ref.isInstanceOf[DraspReference.Brasp] then "" else " of D-RASP"}: ${e.getMessage}")
        out.out.println("UNSUPPORTED")
        return Verdict(1)
    out.err.println(s"Lustre encoding: ${encoding.streams} streams, at most ${encoding.queryValues} query values " +
      s"per aggregate, ${if encoding.nonlinear then "nonlinear" else "linear"} integer arithmetic")
    val empty = Interpreter.accepts(program, Vector.empty)
    ref match
      case DraspReference.Crasp(_, _) if empty =>
        out.err.println("note: the D-RASP program accepts the empty word, which C-RASP rejects (not checked)")
      case DraspReference.Drasp(_) | DraspReference.Brasp(_, _) if empty != ref.accepts(Nil) =>
        out.err.println(s"note: only the ${if empty then "program" else "reference"} accepts the empty word (not checked)")
      case _ => ()
    val lustre = draspProduct(relation, left, encoding.node, m, ref.alphabet)
    def confirm(w: List[String], strict: Boolean): Unit =
      val d = Interpreter.accepts(widened(program, w.length), w.toVector)
      val r = ref.accepts(w)
      out.err.println(onCounterexample(d, r, ref))
      val broken = Comparison.of(relation) match
        case Comparison.Equal    => d != r
        case Comparison.Subset   => d && !r
        case Comparison.Disjoint => d && r
      if strict && !broken then throw RuntimeException(s"the counterexample ${w.mkString(" ")} does not violate the relation")
    if solvers.route != "kind2" then
      return draspHorn(lustre, ref.alphabet, m, timeout, kind2, lustreOut, out, solvers, confirm(_, strict = true))
    draspKind2(lustre, m, timeout, kind2, lustreOut, out, confirm(_, strict = false))

  /** Kind2 on the lockstep product of drasp verify, as Lustre. */
  private[raspv] def draspKind2(lustre: raspv.lustre.Program, m: Map[String, Int], timeout: Int, kind2: Option[String],
      lustreOut: Option[String], out: Out, confirm: List[String] => Unit): Verdict =
    import raspv.lustre.Printer
    val prop = LustreProperty(lustre, m.map(_.swap), Properties.CompareNode, Properties.InVar, m(Properties.EndOfStream),
      m(Properties.Eternity))
    val text = Printer.program(lustre)
    lustreOut.foreach(f => Files.writeString(Path.of(f), text))
    val executable = kind2Executable(kind2)
    val solved = Proc.run(List(executable, "-xml", "--exit_code_mode", "only_errors", "--timeout", timeout.toString),
      Some(timeout + 2.0), Some(text))
    out.err.print(solved.stdout + solved.stderr)
    val (verdict, code) = classifyKind2(solved.code, solved.stdout)
    var witness: Option[List[String]] = None
    if code == 2 then
      witness = try kind2Witness(solved.stdout, prop) catch case _: Exception => None
      witness.foreach { w =>
        out.err.println("counterexample: " + w.mkString(" "))
        confirm(w)
      }
    if verdict == "UNKNOWN" then
      kind2BoundedDepth(solved.stdout).filter(_ != 0).foreach(d =>
        out.err.println(s"bounded: no counterexample on words of length < $d (not a proof)"))
    out.out.println(verdict)
    Verdict(code, witness)

  /** The relations of drasp verify between programs that give a symbol at every position. */
  val DraspSequences: List[String] = List("outputs", "generates")

  /** drasp verify outputs and generates (raspv.drasp.Sequence): 0 PROVED, 2 REFUTED (confirmed by the interpreters),
    * 3 UNKNOWN or BOUNDED (only words up to maxLength were checked), 1 UNSUPPORTED or an error. */
  def draspVerifySequence(relation: String, input: String, reference: String, timeout: Int, kind2: Option[String],
      lustreOut: Option[String], solvers: DraspSolvers, maxLength: Option[Int], out: Out = Out.std): Verdict =
    val program = raspv.drasp.Codec.read(Files.readString(Path.of(input)))
    draspSequence(relation, program, raspv.drasp.Sequence.read(reference, widened), timeout, kind2, lustreOut, solvers, maxLength, out)

  def draspSequence(relation: String, program: raspv.drasp.Program, ref: raspv.drasp.Sequence, timeout: Int,
      kind2: Option[String], lustreOut: Option[String], solvers: DraspSolvers, maxLength: Option[Int], out: Out): Verdict =
    import raspv.drasp.{DraspLustre, Sequence}
    val generates = relation == "generates"
    val p = Sequence.Drasp(program, widened)
    def counterexample(d: Sequence.Difference): Verdict =
      out.err.println("counterexample: " + d.word.mkString(" "))
      out.err.println(d.explain)
      out.out.println("REFUTED")
      Verdict(2, Some(d.word.toList))
    if ref.alphabet != p.alphabet then
      def show(xs: Set[String]) = xs.toList.sorted(using PyOrdering).mkString("{", ", ", "}")
      out.err.println(s"the alphabets differ: ${show(p.alphabet)} and ${show(ref.alphabet)}")
      return Verdict(1)
    val (only, missing) = (ref.symbols.diff(p.symbols), p.symbols.diff(ref.symbols))
    if missing.nonEmpty then out.err.println(s"note: never an output of the reference: ${missing.mkString(", ")}")
    if only.nonEmpty then out.err.println(s"note: never an output of the program: ${only.mkString(", ")}")
    if generates && !ref.hasCheck then
      out.err.println("generates needs a reference with a rule Check, which holds where the program is to give an output")
      return Verdict(1)
    for (a, b) <- p.atStart.zip(ref.atStart) if !generates && a != b do
      out.err.println(s"note: at BOS, before the first letter (not checked), the program gives ${Sequence.show(a)} and the " +
        s"reference ${Sequence.show(b)}")
    if solvers.search || maxLength.isDefined then
      val s = Sequence.search(p, ref, generates, maxLength, solvers.searchSteps.getOrElse(DraspSearchSteps))
      out.err.println(s"search: ${s.words} words of at most ${s.length} letters, ${s.checked} outputs compared")
      for w <- s.ambiguous do
        out.err.println(s"note: after ${w.mkString(" ")} the reference has no single output, although it checks there")
      if s.difference.isDefined then return counterexample(s.difference.get)
      if s.finite then
        out.err.println("these are all words on which an output is checked")
        out.err.println("solver: none")
        out.out.println("PROVED")
        return Verdict(0)
      if maxLength.isDefined then
        out.err.println(s"no difference on words of at most ${maxLength.get} letters; this is not a proof for longer words")
        out.out.println("BOUNDED")
        return Verdict(3)
    val m = raspv.crasp.ToLustre.alphabetMap(ref.alphabet ++ Set(Properties.EndOfStream, Properties.Eternity))
    val product =
      try Sequence.product(p, ref, generates, m)
      catch case e: DraspLustre.Unsupported =>
        out.err.println(s"outside the Lustre encoding: ${e.getMessage}")
        out.out.println("UNSUPPORTED")
        return Verdict(1)
    def confirm(w: List[String]): Unit =
      Sequence.difference(p, ref, generates, w.toVector) match
        case Some(d) => out.err.println(d.explain)
        case None    => throw RuntimeException(s"the interpreters give the same outputs on the counterexample ${w.mkString(" ")}")
    if solvers.route == "kind2" then draspKind2(product, m, timeout, kind2, lustreOut, out, confirm)
    else draspHorn(product, ref.alphabet, m, timeout, kind2, lustreOut, out, solvers.copy(search = solvers.route == "search"), confirm)

  /** The D-RASP program with a symbol output for the rules Out_x of a C-RASP or B-RASP program, as JSON. */
  def draspSymbols(input: String, outFile: Option[String], maxLength: Int): Int =
    try
      val text = raspv.drasp.Codec.write(raspv.drasp.Sequence.read(input, widened).translate(maxLength + 1))
      outFile.fold(print(text))(f => Files.writeString(Path.of(f), text))
      0
    catch case e: raspv.drasp.Unsupported =>
      System.err.println(s"UNSUPPORTED: ${e.getMessage}")
      1

  /** Runs a program with a symbol output on its own output: the output after the last letter is appended while it is
    * a letter, for at most `steps` symbols. */
  def draspGenerate(input: String, word: String, steps: Int): Int =
    val p = raspv.drasp.Codec.read(Files.readString(Path.of(input)))
    val (symbols, end) = raspv.drasp.Sequence.generate(p, readWord(word), steps, widened)
    println(symbols.mkString(" "))
    System.err.println(end)
    0

  val DraspTemplateOptions = List("iters", "restarts", "heads1", "features", "heads2", "outputs", "range")
  def draspConfig(num: (String, Int) => Int): raspv.drasp.Learn.Config =
    raspv.drasp.Learn.Config(heads1 = num("heads1", 2), features = num("features", 3), heads2 = num("heads2", 2),
      outputs = num("outputs", 2), range = num("range", 2), iters = num("iters", 20000),
      restarts = num("restarts", 4), seed = num("seed", 0))

  /** +,word / -,word lines over single-character symbols, without the empty word. */
  def draspSamples(rows: Seq[String]): Seq[(IndexedSeq[String], Boolean)] =
    rows.map(_.strip).filter(r => r.nonEmpty && r != "+," && r != "-,").map { r =>
      if !(r.startsWith("+,") || r.startsWith("-,")) then throw IllegalArgumentException(s"not a sample: $r")
      (r.drop(2).map(_.toString).toVector, r.startsWith("+"))
    }

  def draspLearn(data: String, alphabet: String, outFile: String, c: raspv.drasp.Learn.Config): Int =
    import raspv.drasp.{Codec, Interpreter, Learn}
    val letters = alphabet.split(",", -1).toList
    val samples = draspSamples(splitlines(Files.readString(Path.of(data))))
    val start = now()
    val result = Learn.learn(Learn.Data(letters, samples), c, line => System.err.println(line))
    val program = Learn.program(letters, result.params, samples.map(_._1.length).maxOption.getOrElse(0))
    Files.writeString(Path.of(outFile), Codec.write(program))
    val wrong = samples.count((w, label) => Interpreter.accepts(program, w) != label)
    println(s"${if result.errors == 0 then "fits" else "exhausted"}: ${samples.length - wrong} of ${samples.length} " +
      s"samples right, ${result.params.size} parameters, restart ${result.restart}, ${fixed(now() - start, 1)} s")
    if wrong != result.errors then
      System.err.println(s"warning: the interpreter gets $wrong samples wrong, the learner counted ${result.errors}")
    if result.errors == 0 then 0 else 2

  /** The bottom-up learner of the other dialects (raspv.variants.Synthesis), on the facts that D-RASP can compute. The
    * D-RASP program is compared with what was learned on the samples and on the 1,000 shortest words. */
  def draspBottomUp(letters: List[String], samples: Seq[(IndexedSeq[String], Boolean)], seed: Int, effort: Int,
      avoid: Set[raspv.variants.Synthesis.B], longest: Int, grow: Boolean = false): (raspv.drasp.Program, raspv.variants.Synthesis.Result) =
    import raspv.drasp.{FromCrasp, Interpreter}
    import raspv.variants.{Synthesis, VariantCli}
    if letters.length > 26 then
      throw IllegalArgumentException(s"this learner takes at most 26 symbols, not ${letters.length}; use --learner template")
    // The learner writes C-RASP, whose symbols start with a letter: it sees a to z for any other symbols.
    val names = if letters.forall(_.matches("[a-z]")) then letters else letters.indices.toList.map(i => ('a' + i).toChar.toString)
    val name = letters.zip(names).toMap
    val symbol = name.map(_.swap)
    def named(w: IndexedSeq[String]) =
      w.map(x => name.getOrElse(x, throw IllegalArgumentException(s"'$x' is not in the alphabet ${letters.mkString(" ")}")))
    val r = Synthesis.learn(names, samples.map((w, l) => (named(w), l)), Synthesis.DraspDialect, seed, effort, avoid, grow)
    val translated = FromCrasp.translate(Parser.parse(Synthesis.DraspDialect.print(names, r.accept)), "Out", 301 max (longest + 1))
    val program = translated.copy(alphabet = translated.alphabet.map(symbol))
    val words = (samples.map(_._1) ++ VariantCli.words(letters).take(1000).takeWhile(_.length <= 40).map(_.toIndexedSeq)).toIndexedSeq
    val d = Synthesis.Words(names, words.map(named))
    val ends = d.ends(d.value(r.accept))
    for (w, i) <- words.zipWithIndex do
      if Interpreter.accepts(program, w.toVector) != ((ends(i >> 6) >>> i & 1) != 0) then
        throw IllegalStateException(s"the D-RASP program does not mean what was learned, on ${w.mkString}")
    (program, r)

  /** The budget of drasp synthesize --search: letters read in all, a number and not a time, so that runs are repeatable. */
  val DraspSearchSteps = 100000

  /** Counterexample-guided synthesis of D-RASP programs, as synthesize does for B-RASP and C-RASP, with the
    * D-RASP learner and drasp verify. */
  def draspSynthesize(data: String, alphabet: String, reference: String, outFile: String, rounds: Int,
      log: Option[String], timeout: Int, unknownRetries: Int, kind2: Option[String],
      c: raspv.drasp.Learn.Config, fallback: List[String] = Nil, search: Boolean = false,
      eldarica: Option[String] = None, z3: Option[String] = None, searchSteps: Int = DraspSearchSteps,
      bottomUp: Boolean = false, grow: Boolean = false, moreWords: Int = 0): Int =
    import raspv.drasp.{Codec, Interpreter, Learn}
    import raspv.variants.Synthesis
    for r <- fallback if r == "kind2" || !CraspRoutes.contains(r) do
      throw IllegalArgumentException(s"--fallback: unknown route $r (kind2-ts, chc, eldarica, z3)")
    val letters = alphabet.split(",", -1).toList
    if letters.exists(a => a.codePointCount(0, a.length) != 1) then
      throw IllegalArgumentException("synthesize requires single-character symbols")
    val ref = DraspReference.read(reference)
    // Kind2 on Lustre decides; the search, if any, runs before it and the fallback routes after an UNKNOWN.
    val routes = (if search then List("search") else Nil) ++ ("kind2" :: fallback)
    def verify(program: raspv.drasp.Program): (Verdict, String) =
      def run(route: String) = draspVerifyProgram("equivalent", program, ref, timeout, kind2, None, Out.quiet,
        DraspSolvers(route, eldarica, z3, search = route == "search", searchSteps = Some(searchSteps)))
      val tried = routes.iterator.map(r => (run(r), r))
      // For the other routes, a program outside the encoding or refuted without a word stays undecided.
      val decided = tried.find((v, r) => if r == "kind2" then v.code != 3 else v.code == 0 || v.witness.isDefined)
      decided.getOrElse((Verdict(3), routes.last))
    if ref.alphabet != letters.toSet then
      System.err.println("the alphabet of the reference differs from --alphabet")
      return 1
    try ref.nodes(raspv.crasp.ToLustre.alphabetMap(ref.alphabet))
    catch case e: raspv.drasp.DraspLustre.Unsupported =>
      println(s"UNSUPPORTED: the reference is outside the Lustre encoding of D-RASP: ${e.getMessage}")
      return 1
    val samples = mutable.ArrayBuffer.from(draspSamples(splitlines(Files.readString(Path.of(data)))))
    val writer = log.map(f => Files.newBufferedWriter(Path.of(f), UTF_8))
    val added = mutable.ArrayBuffer.empty[String]
    var unknown = 0
    // The bottom-up learner: programs that it must not find again, and the factor of its limits.
    var avoid = Set.empty[Synthesis.B]
    var effort = 1
    try
      var round = 0
      while round < rounds do
        round += 1
        var start = now()
        val seed = roundSeed(c.seed, round)
        val longest = samples.map(_._1.length).max
        val (program, errors, size, source) =
          if bottomUp then
            val (p, r) = draspBottomUp(letters, samples.toSeq, seed, effort, avoid, longest, grow)
            (p, r.errors, Synthesis.cost(r.accept), Some(r.accept))
          else
            val r = Learn.learn(Learn.Data(letters, samples.toSeq), c.copy(seed = seed))
            (Learn.program(letters, r.params, longest), r.errors, r.params.size, None)
        Files.writeString(Path.of(outFile), Codec.write(program))
        val learnSeconds = now() - start
        val status = if errors == 0 then "fits" else "exhausted"
        val measure = if bottomUp then "size" else "parameters"
        val record = mutable.LinkedHashMap[String, Json]("round" -> Json.num(round.toLong),
          "samples" -> Json.num(samples.length.toLong), "learn" -> Json.str(status),
          "learn_seconds" -> Json.num(Drivers.round(learnSeconds, 2)), measure -> Json.num(size.toLong))
        if bottomUp then
          val st = raspv.drasp.Program.stats(program)
          record("errors") = Json.num(errors.toLong)
          record("operations") = Json.num(st.operations.toLong)
          record("layers") = Json.num(st.layers.toLong)
        start = now()
        val (Verdict(code, decoded), route) = verify(program)
        val verdict = code match
          case 0 => "PROVED"
          case 2 => "REFUTED"
          case 1 => "UNSUPPORTED"
          case _ => "UNKNOWN"
        record("verify") = Json.str(verdict)
        record("verify_seconds") = Json.num(Drivers.round(now() - start, 2))
        if routes.length > 1 && (code == 0 || code == 2) then record("verify_route") = Json.str(route)
        var witness = decoded
        var label = false
        if code == 2 && witness.isDefined then
          label = ref.accepts(witness.get)
          if Interpreter.accepts(widened(program, witness.get.length), witness.get.toVector) == label then witness = None
          else
            record("counterexample") = Json.str(witness.get.mkString)
            record("label") = Json.str(if label then "+" else "-")
        // Further words on which the program and the reference differ.
        val more = if moreWords == 0 || code != 2 || witness.isEmpty then Nil else
          raspv.variants.Learning.further(letters, samples.toSeq, witness.get, seed, moreWords, ref.accepts,
            w => Interpreter.accepts(widened(program, w.length), w))
        if more.nonEmpty then record("more") = Json.arr(more.map((w, l) => Json.str((if l then "+" else "-") + w.mkString))*)
        System.err.println(s"round $round: ${samples.length} samples, learn $status (${fixed(learnSeconds, 1)}s, " +
          s"${if bottomUp then s"size $size" else s"$size parameters"}), $verdict" +
          (if record.contains("counterexample") then s", counterexample ${witness.get.mkString} (${record("label").str})"
           else ""))
        writer.foreach { w =>
          w.write(Json.dumps(Json.Obj(scala.collection.immutable.ListMap.from(record))) + "\n")
          w.flush()
        }
        if code == 0 then
          println(s"PROVED after $round round(s); added ${added.length} counterexample(s): " +
            (if added.isEmpty then "none" else added.mkString(", ")))
          return 0
        if code == 1 then
          println("UNSUPPORTED: the learned program is outside the Lustre encoding")
          return 1
        if code != 2 then
          unknown += 1
          if unknown > unknownRetries || round == rounds then
            println(s"UNKNOWN: verification inconclusive in $unknown round(s)")
            return 3
          avoid ++= source
        else
          if witness.isEmpty then
            throw RuntimeException("verification refuted the program but no counterexample word was recovered")
          val w = witness.get.toVector
          if samples.exists(_._1 == w) then
            // A word that the learner has but could not fit: search more next time.
            avoid ++= source
            effort = (effort * 2) min 4
          else
            samples += ((w, label))
            added += w.mkString
            for (x, l) <- more do
              samples += ((x, l))
              added += x.mkString
      println(s"REFUTED after $rounds round(s); added ${added.length} counterexample(s)")
      2
    finally writer.foreach(_.close())

  /** Compare a D-RASP program with a B-RASP, C-RASP or D-RASP reference on every short word and on random longer
    * words: 0 when they agree, 2 on a disagreement (the shortest such word is printed). C-RASP rejects the empty word,
    * so a C-RASP reference is compared on nonempty words only. */
  def draspCompare(input: String, reference: String, outputRule: String, checkLength: Int, maxWords: Int,
      randomWords: Int, maxLength: Int, seed: Int, precision: Option[Int]): Int =
    import raspv.drasp.{Codec, Interpreter}
    val program = Codec.read(Files.readString(Path.of(input)))
    lazy val text = Files.readString(Path.of(reference))
    val language =
      if reference.endsWith(".brasp") then "brasp" else if isDraspJson(text) then "drasp" else "crasp"
    lazy val refProgram = Codec.read(text)
    val refAlphabet =
      if language == "drasp" then refProgram.alphabet
      else if language == "brasp" then raspv.brasp.Brasp.parse(Files.readString(Path.of(reference))).alphabet
      else Parser.parseFile(Path.of(reference)).alphabet.toList.sorted(using PyOrdering)
    if refAlphabet.toSet != program.alphabet.toSet then
      System.err.println(s"the alphabets differ: {${program.alphabet.mkString(", ")}} and {${refAlphabet.mkString(", ")}}")
      return 1
    val alphabet = program.alphabet
    val (all, length) = checkWords(alphabet, checkLength, maxLength, maxWords, randomWords, seed)
    val words = if language == "crasp" then all.filter(_.nonEmpty) else all
    val answers =
      if language == "drasp" then words.map(Interpreter.accepts(refProgram, _)).toList
      else evaluateWords(language, reference, outputRule, alphabet, words)
    val how = precision.fold("in exact arithmetic")(p => s"at precision $p")
    if language == "crasp" && Interpreter.accepts(program, Vector.empty, precision) then
      System.err.println("note: the D-RASP program accepts the empty word, which C-RASP rejects")
    words.iterator.zip(answers.iterator).find((w, expected) => Interpreter.accepts(program, w, precision) != expected) match
      case Some((w, expected)) =>
        val run = Interpreter.run(program, w, precision)
        System.err.println(s"disagreement on ${showWord(alphabet, w)} (length ${w.length}) $how: the reference " +
          s"${if expected then "accepts" else "rejects"} it")
        if program.next.isDefined then
          run.firstRejected match
            case Some(i) =>
              val next = if i + 1 < run.length then run.letter(i + 1) else program.next.get.end
              System.err.println(s"the D-RASP program does not allow $next at position $i " +
                s"(${if i == 0 then "BOS" else s"after ${showWord(alphabet, w.take(i))}"})")
            case None => System.err.println("the D-RASP program allows every symbol of the word and the end")
          showLogits(run)
        System.err.println("DISAGREES")
        2
      case None =>
        System.err.println(s"agrees with the reference on all ${words.length - randomWords} " +
          s"${if language == "crasp" then "nonempty " else ""}words up to length $length and $randomWords random " +
          s"words up to length $maxLength, $how")
        System.err.println("AGREES")
        0

  /** At most this many short words are run through the transformer of a D-RASP program. */
  val MaxCompileWords = 10000

  /** Compile a D-RASP program into transformer weights (drasp/Compile.scala) and compare the transformer with
    * the D-RASP interpreter in exact arithmetic: AGREES (0), DISAGREES (2) or UNSUPPORTED (1). */
  def draspCompile(input: String, outFile: Option[String], checkLength: Int, maxWords: Int, randomWords: Int,
      maxLength: Int, seed: Int): Int =
    import raspv.drasp.{Codec, Compile, Interpreter, Unsupported}
    val program = Codec.read(Files.readString(Path.of(input)))
    val start = System.nanoTime
    val model =
      try Compile.compile(program, maxLength)
      catch case e: Unsupported =>
        System.err.println(s"cannot compile: ${e.getMessage}")
        println("UNSUPPORTED")
        return 1
    val seconds = "%.2f".formatLocal(java.util.Locale.ROOT, (System.nanoTime - start) / 1e9)
    System.err.println(s"transformer: d_model ${model.dModel}, ${model.layers.length} layers, at most " +
      s"${model.maxHeads} attention heads per layer, FFN width ${model.mlpWidth}, ${model.parameters} parameters, " +
      s"for words up to length $maxLength; compiled in $seconds s")
    if model.margins then
      System.err.println(s"every threshold keeps its margin on all words up to length $maxLength")
    else System.err.println("some thresholds or output logits have no known margin; the check covers the words below only")
    outFile.foreach { f =>
      val path = Path.of(f)
      Option(path.getParent).foreach(Files.createDirectories(_))
      model.save(path)
      System.err.println(s"saved $f")
    }
    val (words, length) = checkWords(program.alphabet, checkLength, maxLength, maxWords, randomWords, seed)
    val wrong = java.util.stream.IntStream.range(0, words.length).parallel
      .filter(k => model.accepts(words(k)) != Interpreter.accepts(program, words(k))).toArray
    if wrong.isEmpty then
      System.err.println(s"agrees with the D-RASP interpreter on all ${words.length - randomWords} words up to length " +
        s"$length and $randomWords random words up to length $maxLength")
      println("AGREES")
      0
    else
      val w = words(wrong.min)
      System.err.println(s"disagreement on ${wrong.length} of ${words.length} words, first " +
        s"${if w.isEmpty then "(empty word)" else showWord(program.alphabet, w)}: interpreter " +
        s"${Interpreter.accepts(program, w)}")
      println("DISAGREES")
      2

  /** Translate a D-RASP program from its JSON into C-RASP: 0 on success, 1 outside the fragment. The
    * empty word, which C-RASP rejects, is reported on stderr when the D-RASP program accepts it. */
  def draspToCrasp(input: String, precision: Option[Int], exact: Boolean, out: Option[String]): Int =
    val program = raspv.drasp.Codec.read(Files.readString(Path.of(input)))
    try
      val inExact = exact || (precision.isEmpty && program.next.isDefined)
      val r = if inExact then raspv.drasp.FromDrasp.translateExact(program)
        else raspv.drasp.FromDrasp.translate(program, precision.getOrElse(0))
      out match
        case Some(f) => Files.writeString(Path.of(f), r.text)
        case None    => print(r.text)
      System.err.println(s"C-RASP: ${r.program.boolRules.length} Boolean and ${r.program.countRules.length} count " +
        s"rules, ${r.text.length} characters, " +
        (if inExact then "in exact arithmetic" else s"at precision ${precision.getOrElse(0)}"))
      if r.acceptsEmpty then
        System.err.println("note: the D-RASP program accepts the empty word, which C-RASP rejects")
      0
    catch
      case e: raspv.drasp.Unsupported =>
        System.err.println(s"UNSUPPORTED: ${e.getMessage}")
        1

  // -- synthesis -----------------------------------------------------------------

  /** Evaluate a program on a word of single-character symbols. */
  def accepts(language: String, program: String, word: Seq[String]): Boolean =
    val text = word.mkString
    val command =
      if language == "brasp" then jvm("brasp", "brasp.Translator", List(program, "--word", text))
      else jvm("crasp", "cli.Evaluate", List(program, "Out", text))
    val result = Proc.run(command, cwd = Some(Root.resolve(language)))
    val answer = if result.code == 0 then splitlines(result.stdout.strip).takeRight(1) else Nil
    if answer != List("true") && answer != List("false") then
      throw RuntimeException(s"cannot evaluate '$text' on $program: ${result.stderr.strip.takeRight(200)}")
    answer == List("true")

  final case class SynthArgs(language: String, data: String, alphabet: String, reference: String, out: String,
      rounds: Int, log: Option[String], seed: Int, iters: Int, restarts: Int, timeout: Int, unknownRetries: Int,
      noCounterexamples: Boolean, slots: Int = 6, depth: Int = 2, balanced: Boolean = true, threads: Int = 1,
      nonempty: Boolean = false, bools: Int = 4, counts: Int = 3, route: String = "kind2",
      allowPastRecursion: Boolean = false)

  /** The learner's seed in a synthesis round (from 1): the given one in round 1, then 1,000,003 apart. The
    * C-RASP learner's restarts are 1,009 apart (cli.DatasetLearning), so runs that start from nearby seeds
    * never repeat a search. */
  def roundSeed(seed: Int, round: Int): Int = seed + 1_000_003 * (round - 1)

  /** Counterexample-guided learning: learn, verify against the reference, add
    * the counterexample with its reference label to the samples, repeat.
    *
    * Each round has a seed of its own (roundSeed). A counterexample that is
    * already in the samples (the learner did not fit them) is not added again.
    * After an UNKNOWN verdict the round is repeated with a new seed and the
    * same samples, at most --unknown-retries times. Exit 0 when a learned program
    * is PROVED equivalent to the reference, 2 when the rounds run out, 3 when
    * verification stays inconclusive, 1 on errors. */
  def synthesize(s: SynthArgs): Int =
    val language = s.language
    if s.alphabet.split(",", -1).exists(a => a.codePointCount(0, a.length) != 1) then
      throw IllegalArgumentException("synthesize requires single-character symbols")
    val rows = mutable.ArrayBuffer.from(splitlines(Files.readString(Path.of(s.data))).map(_.strip).filter(_.nonEmpty))
    if language == "crasp" then rows.filterInPlace(r => r != "+," && r != "-,") // C-RASP learns over nonempty words
    val log = s.log.map(f => Files.newBufferedWriter(Path.of(f), UTF_8))
    val added = mutable.ArrayBuffer.empty[String]
    var unknown = 0
    val work = Files.createTempDirectory("raspv-synth-")
    try
      val data = work.resolve("data.csv")
      var round = 0
      while round < s.rounds do
        round += 1
        Files.writeString(data, rows.mkString("\n") + "\n")
        val learnArgs = LearnArgs(language, data.toString, s.alphabet, s.out, roundSeed(s.seed, round), s.iters,
          s.restarts, s.slots, s.depth, false, s.threads, s.balanced, s.bools, s.counts, s.allowPastRecursion)
        var start = now()
        val learned = Proc.run(learnCommand(learnArgs), cwd = Some(Root.resolve(language)))
        val learnSeconds = now() - start
        val status = learned.code match
          case 0 => "fits"
          case 2 => "exhausted"
          case _ => "error"
        val record = mutable.LinkedHashMap[String, Json]("round" -> Json.num(round.toLong),
          "samples" -> Json.num(rows.length.toLong), "learn" -> Json.str(status),
          "learn_seconds" -> Json.num(Drivers.round(learnSeconds, 2)))
        if status == "error" then
          System.err.print(learned.stderr); System.err.flush()
          throw RuntimeException(s"learner failed in round $round")
        val verify =
          if language == "brasp" then
            VerifyArgs(language, "equivalent", s.reference, Some(s.out), s.timeout, "circuit", abc = defaultAbc,
              nonempty = s.nonempty)
          else VerifyArgs(language, "equivalent", s.reference, Some(s.out), s.timeout, s.route)
        start = now()
        // Keep solver transcripts out of the synthesis log.
        val Verdict(code, decoded) =
          if language == "brasp" then verifyBrasp(verify, Out.quiet) else verifyCrasp(verify, Out.quiet)
        val verdict = code match
          case 0 => "PROVED"
          case 2 => "REFUTED"
          case _ => "UNKNOWN"
        record("verify") = Json.str(verdict)
        record("verify_seconds") = Json.num(Drivers.round(now() - start, 2))
        var witness = decoded
        var label = false
        if code == 2 && witness.isDefined then
          label = accepts(language, s.reference, witness.get)
          if accepts(language, s.out, witness.get) == label then
            witness = None // decoded word does not separate the programs; do not trust it
          else
            record("counterexample") = Json.str(witness.get.mkString)
            record("label") = Json.str(if label then "+" else "-")
        val shown = witness.map(_.mkString).map(w => if w.isEmpty then "(empty word)" else w)
        System.err.println(s"round $round: ${rows.length} samples, learn $status (${fixed(learnSeconds, 1)}s), $verdict" +
          (if record.contains("counterexample") then s", counterexample ${shown.get} (${record("label").str})" else ""))
        log.foreach { w =>
          w.write(Json.dumps(Json.Obj(scala.collection.immutable.ListMap.from(record))) + "\n")
          w.flush()
        }
        if code == 0 then
          println(s"PROVED after $round round(s); added ${added.length} counterexample(s): " +
            (if added.isEmpty then "none" else added.map(w => if w.isEmpty then "(empty word)" else w).mkString(", ")))
          return 0
        if code != 2 then
          unknown += 1
          if unknown > s.unknownRetries || round == s.rounds then
            println(s"UNKNOWN: verification inconclusive in $unknown round(s)")
            return 3
          // otherwise: same samples, new seed
        else if !s.noCounterexamples then // the ablation logs the counterexample but never adds it
          if witness.isEmpty then
            throw RuntimeException("verification refuted the program but no counterexample word was recovered")
          val line = s"${if label then "+" else "-"},${witness.get.mkString}"
          // A word the learner already has but did not fit: learn again with a new seed.
          if !rows.contains(line) then
            rows += line
            added += witness.get.mkString
      println(s"REFUTED after ${s.rounds} round(s); added ${added.length} counterexample(s)")
      2
    finally
      log.foreach(_.close())
      Drivers.deleteTree(work)

  // -- entry point -------------------------------------------------------------------

  def main(argv: List[String]): Int =
    val p = parser()
    val ns =
      try p.parse(argv)
      catch case e: Args.Exit =>
        if e.toStderr then { System.err.print(e.text); System.err.flush() } else print(e.text)
        return e.code
    def str(k: String): String = ns(k).asInstanceOf[String]
    def opt(k: String): Option[String] = Option(ns.getOrElse(k, null)).map(_.asInstanceOf[String])
    def num(k: String, default: Int = 0): Int = ns.get(k).flatMap(Option(_)).map(_.asInstanceOf[Int]).getOrElse(default)
    def optNum(k: String): Option[Int] = ns.get(k).flatMap(Option(_)).map(_.asInstanceOf[Int])
    def bool(k: String, default: Boolean = false): Boolean = ns.get(k).map(_.asInstanceOf[Boolean]).getOrElse(default)
    try
      val action = str("action")
      if action == "build" || action == "test" then
        val languages = if str("language") == "all" then Languages else List(str("language"))
        if action == "build" then
          languages.foreach(classpath(_, force = true))
          return 0
        return languages.iterator
          .map(l => Proc.run(List("sbt", "-batch", "test"), cwd = Some(Root.resolve(l)), capture = false).code)
          .find(_ != 0).getOrElse(0)
      val language = action
      if language == "rasp" then return raspv.variants.VariantCli.run(str("operation"), ns.toMap)
      if language == "drasp" then
        return str("operation") match
          case "translate" =>
            draspToCrasp(str("input"), ns.get("precision").flatMap(Option(_)).map(_.asInstanceOf[Int]), bool("exact"),
              opt("out"))
          case "show" =>
            print(raspv.drasp.Render.program(raspv.drasp.Codec.read(Files.readString(Path.of(str("input"))))))
            0
          case "verify" =>
            val alone = DraspAlone.contains(str("relation"))
            if alone == opt("reference").isDefined then
              try p.error(if alone then "this relation accepts only one program" else "this relation requires a reference")
              catch case e: Args.Exit =>
                System.err.print(e.text); System.err.flush()
                return e.code
            if DraspSequences.contains(str("relation")) then
              draspVerifySequence(str("relation"), str("input"), str("reference"), num("timeout"), opt("kind2"),
                opt("lustre"), DraspSolvers(str("route"), opt("eldarica"), opt("z3")), optNum("max_length")).code
            else draspVerify(str("relation"), str("input"), opt("reference"), str("output_rule"), num("timeout"),
              opt("kind2"), opt("lustre"), DraspSolvers(str("route"), opt("eldarica"), opt("z3")))
          case "symbols" => draspSymbols(str("input"), opt("out"), num("max_length"))
          case "generate" => draspGenerate(str("input"), str("word"), num("steps"))
          case "compile" =>
            draspCompile(str("input"), opt("out"), num("check_length"), num("max_words"), num("random_words"),
              num("max_length"), num("seed"))
          case "learn" =>
            draspLearn(str("data"), str("alphabet"), str("out"), draspConfig(num))
          case "synthesize" =>
            if opt("learner").isEmpty then
              DraspTemplateOptions.find(k => ns.getOrElse(k, null) != null).foreach(k => throw IllegalArgumentException(
                s"--$k is an option of the two-layer learner; add --learner template (the default learner is growing)"))
            draspSynthesize(str("data"), str("alphabet"), str("reference"), str("out"), num("rounds"), opt("log"),
              num("timeout"), num("unknown_retries"), opt("kind2"), draspConfig(num),
              opt("fallback").toList.flatMap(_.split(",")).map(_.strip).filter(_.nonEmpty), bool("search"),
              opt("eldarica"), opt("z3"), num("search_steps"),
              opt("learner").forall(_ != "template"), opt("learner").forall(_ == "growing"),
              optNum("more_words").getOrElse(if opt("learner").forall(_ == "growing") then 40 else 0))
          case "compare" =>
            draspCompare(str("input"), str("reference"), str("output_rule"), num("check_length"), num("max_words"),
              num("random_words"), num("max_length"), num("seed"),
              ns.get("precision").flatMap(Option(_)).map(_.asInstanceOf[Int]))
          case _ =>
            draspEval(str("input"), str("word"), ns.get("precision").flatMap(Option(_)).map(_.asInstanceOf[Int]),
              bool("logits"))
      str("operation") match
        case "learn" =>
          val a = LearnArgs(language, str("data"), str("alphabet"), str("out"), num("seed"), num("iters"),
            num("restarts"), num("slots", 6), num("depth", 2), bool("tokens"), num("threads", 1),
            bool("balanced", true), num("bools", 4), num("counts", 3), bool("allow_past_recursion"))
          Proc.run(learnCommand(a), cwd = Some(Root.resolve(language)), capture = false).code
        case "synthesize" =>
          synthesize(SynthArgs(language, str("data"), str("alphabet"), str("reference"), str("out"), num("rounds"),
            opt("log"), num("seed"), num("iters"), num("restarts"), num("timeout"), num("unknown_retries"),
            bool("no_counterexamples"), num("slots", 6), num("depth", 2), bool("balanced", true), num("threads", 1),
            bool("nonempty"), num("bools", 4), num("counts", 3), opt("route").getOrElse("kind2"),
            bool("allow_past_recursion")))
        case "eval" =>
          val command =
            if language == "brasp" then jvm(language, "brasp.Translator", List(str("input"), "--word", str("word")))
            else jvm(language, "cli.Evaluate", List(str("input"), str("output_rule"), str("word")))
          Proc.run(command, cwd = Some(Root.resolve(language)), capture = false).code
        case "score" =>
          scoreDataset(language, str("input"), str("data"), opt("output_rule").getOrElse("Out"), bool("json"))
        case "compile" if str("backend") == "tracr" =>
          compileTracr(language, str("input"), opt("output_rule").getOrElse("Out"), opt("out"), opt("python"),
            num("check_length"), num("random_words"), optNum("max_length").getOrElse(TracrLength), num("seed"))
        case "translate" if str("to") == "tracr" =>
          print(tracrProgram(language, str("input"), opt("output_rule").getOrElse("Out")).python)
          0
        case "compile" =>
          compileCrasp(str("input"), opt("out"), str("output_rule"), num("check_length"), num("random_words"),
            optNum("max_length").getOrElse(300), num("seed"))
        case "translate" if str("to") == "drasp" =>
          translateDrasp(DraspArgs(language, str("input"), opt("output_rule").getOrElse("Out"), opt("out"),
            num("max_length"), num("check_length"), num("max_words"), num("random_words"), num("seed"),
            num("precision"), bool("check", true), bool("json")))
        case "translate" =>
          if language == "brasp" then
            Proc.run(jvm(language, "brasp.Translator", List(str("input"), "--ltl")), cwd = Some(Root.resolve(language)),
              capture = false).code
          else
            println(Properties.craspToLustre(Path.of(str("input")), str("output_rule")))
            0
        case _ => // verify
          val relation = str("relation")
          val binary = relation != "empty" && relation != "check"
          if binary != opt("other").isDefined then
            try p.error(if binary then "this relation requires two programs" else "this relation accepts only one program")
            catch case e: Args.Exit =>
              System.err.print(e.text); System.err.flush()
              return e.code
          if language == "brasp" then
            verifyBrasp(VerifyArgs(language, relation, str("input"), opt("other"), num("timeout"), str("route"),
              abc = str("abc"), nonempty = bool("nonempty"))).code
          else
            verifyCrasp(VerifyArgs(language, relation, str("input"), opt("other"), num("timeout"), str("route"),
              outputRule = str("output_rule"), otherOutputRule = str("other_output_rule"), config = opt("config"),
              kind2 = opt("kind2"), eldarica = opt("eldarica"), z3 = opt("z3"))).code
    catch
      case _: TimeoutExpired =>
        System.err.println("UNKNOWN: timeout")
        3
      case _: InterruptedException => 130
      case _: StackOverflowError =>
        System.err.println("raspv: stack overflow (rerun with a larger -Xss)")
        1
      case e: Exception =>
        System.err.println(s"raspv: ${Option(e.getMessage).getOrElse(e.getClass.getSimpleName)}")
        1
