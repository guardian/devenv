package com.gu.devenv.integration

import cats.syntax.all.*
import com.gu.devenv.Filesystem.FileSystemStatus
import com.gu.devenv.integration.IntegrationTestHelpers.*
import com.gu.devenv.modules.Modules.ModuleResolutionError
import com.gu.devenv.{Devenv, GenerateResult, UserDevcontainerStatus}
import io.circe.parser.*
import org.scalatest.TryValues
import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers

import java.nio.file.{Files, Path}
import java.util.Base64
import scala.util.Try

def getBase64StringsDecoded(devcontainerDir: Path, value1: String) =
  Files
    .readString(devcontainerDir.resolve(value1))
    .split("""\\"""")
    .map(s => Try(Base64.getDecoder.decode(s)))
    .flatMap(s => s.toOption.map(b => String(b)))

class GenerateIntegrationTest extends AnyFreeSpec with Matchers with TryValues {

  "generate" - {
    "generating for an uninitialized directory" - {
      "should return NotInitialized result" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result shouldBe GenerateResult.NotInitialized
        }

      "should not create any files" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          Files.exists(devcontainerDir) shouldBe false
        }
    }

    "generating with placeholder project name" - {
      "should return ConfigNotCustomized result" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result shouldBe GenerateResult.ConfigNotCustomized
        }

      "should not create devcontainer.json files" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          Files.exists(devcontainerDir.resolve("user/devcontainer.json")) shouldBe false
          Files.exists(devcontainerDir.resolve("shared/devcontainer.json")) shouldBe false
        }
    }

    "generating a basic project config" - {
      "should create only the shared devcontainer.json file" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          // Initialize and customize
          Devenv.init(devcontainerDir, modules).success.value
          val devenvFile = devcontainerDir.resolve("devenv.yaml")
          Files.writeString(devenvFile, basicProjectConfig)

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result match {
            case GenerateResult.Success(userStatus, sharedStatus) =>
              userStatus shouldBe UserDevcontainerStatus.Skipped
              sharedStatus shouldBe FileSystemStatus.Created
            case _ => fail("Expected Success result")
          }

          Files.exists(devcontainerDir.resolve("user/devcontainer.json")) shouldBe false
          Files.exists(devcontainerDir.resolve("shared/devcontainer.json")) shouldBe true
        }

      "should generate valid JSON devcontainer files" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), basicProjectConfig)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

          parse(sharedJson).isRight shouldBe true
        }

      "should include project name in generated files" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), basicProjectConfig)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

          sharedJson should include("\"My Test Project\"")
        }

      "should update existing devcontainer files on subsequent generation" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), basicProjectConfig)

          // First generation
          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val firstJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

          // Update the project config
          val updatedConfig =
            basicProjectConfig.replace("My Test Project", "Updated Project Name")
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), updatedConfig)

          // Second generation
          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result match {
            case GenerateResult.Success(userStatus, sharedStatus) =>
              userStatus shouldBe UserDevcontainerStatus.Skipped
              sharedStatus shouldBe FileSystemStatus.AlreadyExists
            case _ => fail("Expected Success result")
          }

          // Verify the file was actually updated with new content
          val secondJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))
          secondJson should include("Updated Project Name")
          secondJson should not include "My Test Project"
          firstJson should not equal secondJson
        }

      "should keep an existing user devcontainer file up to date" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")
          val userFile        = devcontainerDir.resolve("user/devcontainer.json")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), basicProjectConfig)
          Files.createDirectories(userFile.getParent)
          Files.writeString(userFile, "{}")

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result shouldBe GenerateResult.Success(
            UserDevcontainerStatus.UpdatedWithoutUserConfig,
            FileSystemStatus.Created
          )

          Files.readString(userFile) shouldBe
            Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))
        }
    }

    "generating a project config merged with a user config" - {
      "should merge user plugins into project plugins" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), projectConfigWithPlugins)
          Files.writeString(userConfigDir.resolve("devenv.yaml"), userConfigWithPlugins)

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result shouldBe GenerateResult.Success(
            UserDevcontainerStatus.Written(FileSystemStatus.Created),
            FileSystemStatus.Created
          )

          val userJson = Files.readString(devcontainerDir.resolve("user/devcontainer.json"))

          // User devcontainer should have both project and user plugins
          userJson should include("project-plugin-1")
          userJson should include("project-plugin-2")
          userJson should include("user-plugin-1")
          userJson should include("user-plugin-2")
        }

      "should not include user plugins in shared devcontainer" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), projectConfigWithPlugins)
          Files.writeString(userConfigDir.resolve("devenv.yaml"), userConfigWithPlugins)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

          // Shared devcontainer should only have project plugins
          sharedJson should include("project-plugin-1")
          sharedJson should include("project-plugin-2")
          sharedJson should not include "user-plugin-1"
          sharedJson should not include "user-plugin-2"
        }

      "should merge user dotfiles into user devcontainer" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), basicProjectConfig)
          Files.writeString(userConfigDir.resolve("devenv.yaml"), userConfigWithDotfiles)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val userJson = Files.readString(devcontainerDir.resolve("user/devcontainer.json"))

          userJson should include("dotfiles")
          userJson should include("github.com/myuser/dotfiles")
        }

      "should not include dotfiles in shared devcontainer" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), basicProjectConfig)
          Files.writeString(userConfigDir.resolve("devenv.yaml"), userConfigWithDotfiles)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

          sharedJson should not include "dotfiles"
        }
    }

    "generating a project that includes modules" - {
      "should apply mise module features" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), projectConfigWithMise)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))
          sharedJson should include("hverlin.mise-vscode")
          sharedJson should include("com.github.l34130.mise")

          // We are no longer mounting mise
          sharedJson should not include ("DEVENV_MISE_CACHE_MOUNT_DIR")
          sharedJson should not include ("/mnt/mise-cache")
          sharedJson should not include ("${containerEnv:PATH}:/mnt/mise-cache/shims")

          getBase64StringsDecoded(devcontainerDir, "shared/devcontainer.json")
            .exists(_.contains("mise install")) shouldBe true
        }

      "should apply multiple modules" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(
            devcontainerDir.resolve("devenv.yaml"),
            projectConfigWithMultipleModules
          )

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          getBase64StringsDecoded(devcontainerDir, "shared/devcontainer.json")
            .exists(_.contains("mise install")) shouldBe true

        }

      "should apply the github-copilot module" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), projectConfigWithGithubCopilot)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          getBase64StringsDecoded(devcontainerDir, "shared/devcontainer.json")
            .exists(_.contains("https://github.com/guardian/agentsy.git")) shouldBe true
        }

      "should fail with unknown module" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(
            devcontainerDir.resolve("devenv.yaml"),
            projectConfigWithUnknownModule
          )

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result shouldBe GenerateResult.InvalidModules(
            ModuleResolutionError.UnknownModule("unknown-module")
          )
        }

      "should fail before writing files when a module dependency is not enabled" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(
            devcontainerDir.resolve("devenv.yaml"),
            projectConfigWithMissingModuleDependency
          )

          val result = Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          result shouldBe GenerateResult.InvalidModules(
            ModuleResolutionError.DependencyNotEnabled("github-copilot", "mise")
          )
          Files.exists(devcontainerDir.resolve("user/devcontainer.json")) shouldBe false
          Files.exists(devcontainerDir.resolve("shared/devcontainer.json")) shouldBe false
        }
    }

    "generating a complex project with modules and user config" - {
      "should merge all configurations correctly" in
        (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
          val devcontainerDir = rootDir.resolve(".devcontainer")

          Devenv.init(devcontainerDir, modules).success.value
          Files.writeString(devcontainerDir.resolve("devenv.yaml"), complexProjectConfig)
          Files.writeString(userConfigDir.resolve("devenv.yaml"), userConfigWithPlugins)

          Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

          val userJson   = Files.readString(devcontainerDir.resolve("user/devcontainer.json"))
          val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

          // Both should not have mise module mounts because we don't mount mise any more
          userJson should not include ("mise-cache-volume")
          sharedJson should not include ("mise-cache-volume")

          // Both should have project plugins
          userJson should include("project-plugin-1")
          sharedJson should include("project-plugin-1")

          // Only user should have user plugins
          userJson should include("user-plugin-1")
          sharedJson should not include "user-plugin-1"

          // Both should have project config
          userJson should include("Complex Project")
          sharedJson should include("Complex Project")

          // User should have merged mise plugins from module and user plugins
          userJson should include("hverlin.mise-vscode")
          userJson should include("com.github.l34130.mise")
        }
    }

    /** Debug helper: prints generated devcontainer.json for manual inspection.
      *
      * To use, change `ignore` to `in` and run: sbt "core/testOnly *GenerateIntegrationTest -- -z
      * \"print generated devcontainer\""
      */
    "print generated devcontainer for debugging" ignore
      (tempDir, tempDir, testModules).tupled.run { (rootDir, userConfigDir, modules) =>
        val devcontainerDir = rootDir.resolve(".devcontainer")

        Devenv.init(devcontainerDir, modules).success.value
        Files.writeString(devcontainerDir.resolve("devenv.yaml"), complexProjectConfig)
        Files.writeString(userConfigDir.resolve("devenv.yaml"), userConfigWithPlugins)

        Devenv.generate(devcontainerDir, userConfigDir, modules).success.value

        val userJson   = Files.readString(devcontainerDir.resolve("user/devcontainer.json"))
        val sharedJson = Files.readString(devcontainerDir.resolve("shared/devcontainer.json"))

        println("=== User devcontainer.json ===")
        println(userJson)
        println("\n=== Shared devcontainer.json ===")
        println(sharedJson)
      }
  }
}
