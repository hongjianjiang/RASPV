// The raspv command line (see ../raspv): the C-RASP translations (Lustre,
// Horn clauses, transformers), the solver drivers, and the commands that run
// the two Scala projects ../brasp and ../crasp in their own JVMs.
lazy val root = (project in file("."))
  .settings(
    name := "raspv",
    scalaVersion := "3.7.3",
    scalacOptions ++= Seq("-deprecation", "-feature"),
    libraryDependencies += "org.scalameta" %% "munit" % "1.0.0" % Test,
    Compile / mainClass := Some("raspv.Main"),
    assembly / mainClass := Some("raspv.Main"),
    assembly / assemblyJarName := "raspv.jar",
    Test / fork := true,
    // One JVM per suite: Cli.Root is fixed by its first use, and CliSuite needs its own.
    Test / testGrouping := (Test / definedTests).value.map(t => Tests.Group(t.name, Seq(t),
      Tests.SubProcess((Test / forkOptions).value))),
    Test / javaOptions += "-Xss64m",
  )
