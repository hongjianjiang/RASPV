package raspv

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** Byte-for-byte parity with the Python C-RASP code. Runs when the Python
  * reference outputs exist: create them with
  *   PYTHONHASHSEED=0 python3 cli/golden/make_golden.py cli/target/golden-py
  * (or point GOLDEN_PY at them). The Scala outputs go to cli/target/golden-scala. */
class GoldenSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(60, "min")
  val cliDir: Path = Path.of("").toAbsolutePath
  val expected: Path = sys.env.get("GOLDEN_PY").map(Path.of(_)).getOrElse(cliDir.resolve("target/golden-py"))

  test("only the six very large programs of too-large.txt are left out of the comparison") {
    val (_, out) = raspv.golden.GoldenDump.inputs(cliDir.getParent)
    for (f, name) <- out do assertEquals(f.split('/').last, name)
    assertEquals(out.map(_._2).distinct.sorted,
      List("ratio-1024.crasp", "ratio-512.crasp", "run-1024.crasp", "run-1025.crasp", "run-512.crasp", "run-513.crasp"))
    println(s"left out: ${out.groupBy(_._2).toList.sortBy(_._1).map((n, fs) => s"$n (${fs.length} files)").mkString(", ")}")
  }

  test("Scala translations equal the Python ones on every program and pair") {
    assume(Files.isDirectory(expected), s"no Python reference outputs at $expected")
    // A program without Python outputs would drop out silently.
    val missing = raspv.golden.GoldenDump.inputs(cliDir.getParent)._1
      .filterNot(f => Files.exists(expected.resolve("parse").resolve(raspv.golden.GoldenDump.key(f))))
    assert(missing.isEmpty, s"${missing.length} programs have no Python outputs; run make_golden.py again: ${missing.take(20).mkString(", ")}")
    val actual = cliDir.resolve("target/golden-scala")
    sys.props("golden.root") = cliDir.getParent.toString
    raspv.golden.GoldenDump.main(Array(actual.toString))
    val files = Files.walk(expected).iterator.asScala.filter(Files.isRegularFile(_)).toList
    val different = files.filter { f =>
      val other = actual.resolve(expected.relativize(f).toString)
      !Files.exists(other) || {
        val (x, y) = (Files.readString(f), Files.readString(other))
        // Both reject a syntax error, each with its own parser's message.
        x != y && !(x.startsWith("ERROR") && y.startsWith("ERROR"))
      }
    }
    assert(files.nonEmpty)
    assert(different.isEmpty, s"${different.length} of ${files.length} differ, e.g. ${different.take(5).mkString(", ")}")
  }
