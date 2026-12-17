package com.gu.devenv

import com.gu.devenv.modules.Modules.ResolvedModules
import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.{OptionValues, TryValues}

import scala.util.Success

/** Unit tests for Config object functions (parsing and merging).
  *
  * Note: JSON generation is tested separately in ProjectConfigJsonTest using property-based tests.
  * End-to-end integration with file system operations is tested in integration/ package.
  */
class ConfigTest
    extends AnyFreeSpec
    with Matchers
    with TryValues
    with OptionValues
    with HavingMatchers {

  "parseProjectConfig" - {
    "parses a complete project config from YAML" in {
      val exampleConfig =
        scala.io.Source.fromResource("projectConfig.yaml").mkString
      val Success(projectConfig) =
        Config.parseProjectConfig(exampleConfig).success

      projectConfig should have(
        "name" as "Scala SBT Development Container",
        "modules" as List("mise"),
        "forwardPorts" as List(
          ForwardPort.SamePort(8080),
          ForwardPort.DifferentPorts(8000, 9000)
        ),
        "remoteEnv" as List(
          Env("SBT_OPTS", "-Xmx2G -XX:+UseG1GC"),
          Env("JAVA_HOME", "/usr/lib/jvm/java-17-openjdk-amd64")
        ),
        "containerEnv" as List(
          Env("EXAMPLE", "foo"),
          Env("EXAMPLE+2", "bar")
        ),
        "mounts" as List(
          Mount.ExplicitMount(
            "${localWorkspaceFolder}/.ivy2",
            "/home/vscode/.ivy2",
            "volume"
          ),
          Mount.ExplicitMount(
            "${localWorkspaceFolder}/.sbt",
            "/home/vscode/.sbt",
            "volume"
          )
        ),
        "postCreateCommand" as List(
          Command("sbt update", "/workspaces/project/subdir", Some("postCreateCommand1")),
          Command("sbt compile", "subdir", Some("postCreateCommand2"))
        ),
        "postStartCommand" as List(
          Command("echo 'Container started successfully'", ".", Some("postStartCommand"))
        ),
        "features" as Map(
          "ghcr.io/devcontainers/features/docker-in-docker:1" -> Json.obj()
        ),
        "updateRemoteUserUID" as true
      )
    }
  }

  "parseUserConfig" - {
    "parses a complete user config from YAML" in {
      val exampleConfig =
        scala.io.Source.fromResource("userConfig.yaml").mkString
      val Success(userConfig) =
        Config.parseUserConfig(exampleConfig).success

      userConfig should have(
        "plugins" as Some(
          Plugins(
            List("com.github.copilot", "com.github.gtache.lsp"),
            List("GitHub.copilot")
          )
        ),
        "mounts" as List(
          Mount.ExplicitMount(
            "${localWorkspaceFolder}/.coursier",
            "/home/vscode/.cache/coursier",
            "volume"
          ),
          Mount.ShortMount("${localWorkspaceFolder}/.npmrc:/home/vscode/.npmrc")
        ),
        "dotfiles" as Some(
          Dotfiles(
            "https://github.com/example/dotfiles.git",
            "~",
            "install.sh"
          )
        )
      )
    }

    "parses an empty user config file" in {
      val emptyConfig         = ""
      val Success(userConfig) =
        Config.parseUserConfig(emptyConfig).success
      userConfig shouldBe UserConfig.empty
    }

    "parses a user config file with only comments" in {
      val commentsOnlyConfig = """# This is a comment
                                 |# Another comment
                                 |""".stripMargin
      val Success(userConfig) =
        Config.parseUserConfig(commentsOnlyConfig).success

      userConfig shouldBe UserConfig.empty
    }

    "ignores a legacy containerSize setting" in {
      Config.parseUserConfig("containerSize: small").success.value shouldBe UserConfig.empty
    }
  }

  "mergeConfigs" - {
    "merges user config into project config correctly" in {
      val projectConfigYaml =
        scala.io.Source.fromResource("projectConfig.yaml").mkString
      val userConfigYaml =
        scala.io.Source.fromResource("userConfig.yaml").mkString

      val Success(projectConfig) =
        Config.parseProjectConfig(projectConfigYaml).success
      val Success(userConfig) =
        Config.parseUserConfig(userConfigYaml).success

      val merged = Config.mergeConfigs(projectConfig, Some(userConfig))

      // Plugins should be merged and deduplicated (project plugins + user plugins)
      merged.plugins should have(
        "intellij" as List(
          "org.intellij.scala",
          "com.github.gtache.lsp",
          "com.github.copilot"
        ),
        "vscode" as List("scalameta.metals", "scala-lang.scala", "GitHub.copilot")
      )
      merged.mounts shouldBe (
        projectConfig.mounts ++ userConfig.mounts
      )

      merged.onCreateCommand should have length 1
      // Dotfiles commands should be prepended to postCreateCommand
      merged.postCreateCommand should have length 4
      merged.postCreateCommand.take(2) shouldBe List(
        Command("git clone https://github.com/example/dotfiles.git ~", ".", Some("clone")),
        Command("install.sh", "~", Some("dotfiles"))
      )
      merged.postCreateCommand.drop(2) shouldBe projectConfig.postCreateCommand

      // Other fields should remain unchanged from project config
      merged should have(
        "name" as projectConfig.name,
        "forwardPorts" as projectConfig.forwardPorts,
        "remoteEnv" as projectConfig.remoteEnv,
        "containerEnv" as projectConfig.containerEnv,
        "postStartCommand" as projectConfig.postStartCommand,
        "features" as projectConfig.features,
        "updateRemoteUserUID" as projectConfig.updateRemoteUserUID,
        "runArgs" as projectConfig.runArgs
      )
    }

    "preserves explicit project runArgs when merging user config" in {
      val project = ProjectConfig("test", runArgs = List("--memory=2g"))
      Config.mergeConfigs(project, Some(UserConfig.empty)).runArgs shouldBe project.runArgs
    }

    "leaves project config unchanged when user config is None" in {
      val projectConfigYaml =
        scala.io.Source.fromResource("projectConfig.yaml").mkString
      val Success(projectConfig) =
        Config.parseProjectConfig(projectConfigYaml).success

      val merged = Config.mergeConfigs(projectConfig, None)

      merged shouldBe projectConfig
    }

    "generates explicit project runArgs in both devcontainer files" in {
      val args                   = List("--memory=2g", "--cpus=2")
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test", runArgs = args),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          None
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor.downField("runArgs").as[List[String]] shouldBe Right(
        args :+ "--shm-size=512m"
      )
    }

    "defaults shm size in both devcontainer files" in {
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          None
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor.downField("runArgs").as[List[String]] shouldBe Right(
        List("--shm-size=512m")
      )
    }

    "lets the escape hatch override the shm size in both devcontainer files" in {
      val escapeHatch            = Json.obj("runArgs" -> Json.arr(Json.fromString("--shm-size=4g")))
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test", runArgs = List("--shm-size=1g")),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          Some(escapeHatch)
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor.downField("runArgs").as[List[String]] shouldBe Right(
        List("--shm-size=4g")
      )
    }
  }

  "initializeCommand" - {
    val defaultPull = Config.pullImageCommand(Config.fixedImage)
    val examplePull = Config.pullImageCommand("example/image:1")

    "pulls the default image without an escape hatch" in {
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          None
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor
        .downField("initializeCommand")
        .as[String] shouldBe Right(defaultPull)
    }

    "pulls the escape hatch image" in {
      val escapeHatch            = Json.obj("image" -> Json.fromString("example/image:1"))
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          Some(escapeHatch)
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor
        .downField("initializeCommand")
        .as[String] shouldBe Right(examplePull)
    }

    "pulls the escape hatch image in parallel with the escape hatch initializeCommand" in {
      val escapeHatch = Json.obj(
        "image"             -> Json.fromString("example/image:1"),
        "initializeCommand" -> Json.fromString("echo hello")
      )
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          Some(escapeHatch)
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor
        .downField("initializeCommand")
        .as[Json] shouldBe Right(
        Json.obj(
          "escapeHatch" -> Json.fromString("echo hello"),
          "pullImage"   -> Json.fromString(examplePull)
        )
      )
    }

    "pulls the default image in parallel with the escape hatch initializeCommand" in {
      val escapeHatch            = Json.obj("initializeCommand" -> Json.fromString("echo hello"))
      val (userJson, sharedJson) = Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          Some(escapeHatch)
        )
        .success
        .value

      for {
        json <- List(userJson, sharedJson)
      } parse(json).toOption.value.hcursor
        .downField("initializeCommand")
        .as[Json] shouldBe Right(
        Json.obj(
          "escapeHatch" -> Json.fromString("echo hello"),
          "pullImage"   -> Json.fromString(defaultPull)
        )
      )
    }

    "fails when the escape hatch removes the image" in {
      Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          Some(Json.obj("image" -> Json.Null))
        )
        .isFailure shouldBe true
    }

    "fails when the escape hatch initializeCommand is invalid" in {
      Config
        .generateConfigs(
          ProjectConfig("test"),
          Some(UserConfig.empty),
          ResolvedModules.empty,
          Some(Json.obj("initializeCommand" -> Json.fromInt(1)))
        )
        .isFailure shouldBe true
    }
  }

  "withDefaultInitializeCommand" - {
    val pull = Config.pullImageCommand("example/image:1")

    "runs the pull in parallel with an array initializeCommand" in {
      val json = Json.obj(
        "image"             -> Json.fromString("example/image:1"),
        "initializeCommand" -> List("echo", "hello").asJson
      )
      Config
        .injectDockerPullIntoInitializeCommand(json)
        .flatMap(_.hcursor.downField("initializeCommand").as[Json]) shouldBe Right(
        Json.obj(
          "escapeHatch" -> List("echo", "hello").asJson,
          "pullImage"   -> Json.fromString(pull)
        )
      )
    }

    "runs the pull in parallel with an object initializeCommand" in {
      val json = Json.obj(
        "image"             -> Json.fromString("example/image:1"),
        "initializeCommand" -> Json.obj("hello" -> Json.fromString("echo hello"))
      )
      Config
        .injectDockerPullIntoInitializeCommand(json)
        .flatMap(_.hcursor.downField("initializeCommand").as[Json]) shouldBe Right(
        Json.obj(
          "hello"     -> Json.fromString("echo hello"),
          "pullImage" -> Json.fromString(pull)
        )
      )
    }

    "fails when there is no image" in {
      val json = Json.obj("name" -> Json.fromString("test"))
      Config.injectDockerPullIntoInitializeCommand(json).isLeft shouldBe true
    }
  }

  "combineCommands" - {
    "should wrap all commands in brackets before the tee" in {
      val commandMaybe = Config.combineCommands(
        List(Command("ls 1", ".", Some("one")), Command("ls 2", ".", Some("two"))),
        "someLogFile"
      )

      val pattern1 =
        "\\(printf .* Starting one.* && \\(cd . && ls 1 && printf .* Finished one.*\\) \\|\\| printf .* Errored! one.*\\)"
      val pattern2 =
        "\\(printf .* Starting two.* && \\(cd . && ls 2 && printf .* Finished two.*\\) \\|\\| printf .* Errored! two.*\\)"
      val bothPatterns = s"\\($pattern1 && $pattern2\\) 2>&1 \\| sudo tee.*"

      val pattern = bothPatterns.r
      commandMaybe.isDefined shouldBe (true)
      commandMaybe.map(command => pattern.matches(command) shouldBe true)
    }

    "should append trailing commands, even with no configured commands" in {
      val commandMaybe = Config.combineCommands(
        Nil,
        "someLogFile",
        trailingCommands = List(Command.renderCompletionMessage)
      )

      commandMaybe.isDefined shouldBe (true)
      commandMaybe.map(_ should include("Setup complete"))
    }

    "should be empty with no commands and no completion message" in {
      Config.combineCommands(Nil, "someLogFile") shouldBe empty
    }
  }
}
