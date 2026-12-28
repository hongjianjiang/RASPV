package raspv.tracr

import java.nio.file.{Files, Path}
import raspv.util.{Json, Proc}

/** Runs cli/tracr/raspv_tracr.py, which compiles a RASP program with Tracr. */
object Backend:
  final case class Sizes(layers: Int, heads: Int, width: Int, keySize: Int, mlp: Int, parameters: Long,
      seconds: Double)

  /** The Python with Tracr: the option, then TRACR_PYTHON, then python3. */
  def python(option: Option[String]): String =
    val name = option.filter(_.nonEmpty).orElse(sys.env.get("TRACR_PYTHON").filter(_.nonEmpty)).getOrElse("python3")
    Proc.which(name).getOrElse(throw RuntimeException(
      s"Python not found: $name; pass --python /path/to/python or set TRACR_PYTHON"))

  /** Compile for words of 1 to maxLength letters, and run the transformer on the words. */
  def compile(root: Path, python: String, program: Program, maxLength: Int, out: Option[String],
      words: Seq[Vector[String]]): (Sizes, List[Boolean]) =
    val job = Files.createTempFile("raspv-tracr", ".json")
    try
      Files.writeString(job, Json.dumps(Json.obj("program" -> Json.str(program.python),
        "max_length" -> Json.num(maxLength.toLong), "out" -> Json.opt(out),
        "words" -> Json.arr(words.map(Json.strs)*))))
      val run = Proc.run(List(python, root.resolve("cli/tracr/raspv_tracr.py").toString, "compile", job.toString),
        stderrToParent = true, env = Map("JAX_PLATFORMS" -> sys.env.getOrElse("JAX_PLATFORMS", "cpu")))
      if run.code == 3 then
        throw RuntimeException(s"$python cannot import Tracr; install it (see README.md) and pass --python or set " +
          "TRACR_PYTHON")
      if run.code != 0 then throw RuntimeException("Tracr failed to compile the program")
      val r = Json.parse(run.stdout.linesIterator.toList.last)
      val sizes = Sizes(r("layers").int, r("heads").int, r("width").int, r("key_size").int, r("mlp").int,
        r("parameters").num.toLong, r("seconds").num)
      val answers = r("answers").str.map(_ == '1').toList
      if answers.length != words.length then throw RuntimeException("the transformer did not answer every word")
      (sizes, answers)
    finally Files.deleteIfExists(job)
