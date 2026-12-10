package com.gu.devenv

import cats.*
import com.gu.devenv.Filesystem.PLACEHOLDER_PROJECT_NAME
import com.gu.devenv.Utils.*
import com.gu.devenv.modules.Modules
import com.gu.devenv.modules.Modules.Module

import java.nio.file.{Files, NoSuchFileException, Path}
import scala.language.implicitConversions
import scala.util.{Success, Try}

object Devenv {

  /** Sets up the .devcontainer directory structure with necessary subdirectories and files.
    *
    * The provided path is treated as the root .devcontainer directory where the following will be
    * created:
    *   - .gitignore (to exclude the user directory created by generate)
    *   - devenv.yaml (a 'blank' project-specific configuration file)
    */
  def init(devcontainerDir: Path, modules: List[Module]): Try[InitResult] = {
    val devEnvPaths = Filesystem.resolveDevenvPaths(devcontainerDir)

    for {
      devcontainerStatus <- Filesystem.createDirIfNotExists(
        devEnvPaths.devcontainerDir
      )
      gitignoreStatus <- Filesystem.setupGitignore(devEnvPaths.gitignoreFile)
      devenvStatus    <- Filesystem.setupDevenv(devEnvPaths.devenvFile, modules)
      readmeStatus    <- Filesystem.setupReadme(devEnvPaths.readmeFile)
    } yield InitResult(
      devcontainerStatus,
      gitignoreStatus,
      devenvStatus,
      readmeStatus
    )
  }

  /** Generates the devcontainer.json files for user-specific and shared configurations by merging
    * the project and user configurations.
    *
    * The user-specific file is only written when the user has a configuration file, or when the
    * user-specific file already exists.
    *
    * Uses the provided paths to locate the .devcontainer directory and the user's configuration
    * file.
    */
  def generate(
      devcontainerDir: Path,
      userConfigPath: Path,
      modules: List[Module]
  ): Try[GenerateResult] = withConditions {
    val devEnvPaths = Filesystem.resolveDevenvPaths(devcontainerDir)
    val userPaths   = Filesystem.resolveUserConfigPaths(userConfigPath)

    for {
      // stop if the devenv directory does not exist
      _ <- exitIf(
        !Files.exists(devEnvPaths.devenvFile),
        GenerateResult.NotInitialized
      )
      projectConfig <- Config.loadProjectConfig(devEnvPaths.devenvFile).liftF
      // stop if the project config has not been configured
      _ <- exitIf(
        projectConfig.name == PLACEHOLDER_PROJECT_NAME,
        GenerateResult.ConfigNotCustomized
      )
      resolvedModules <- Modules
        .resolveModules(projectConfig.modules, modules)
        .orExit(GenerateResult.InvalidModules.apply)
      maybeUserConfig <- Config.loadUserConfig(userPaths.devenvConf).liftF
      escapeHatch     <- Config.loadEscapeHatch(devEnvPaths.escapeHatch).liftF
      (userJson, sharedJson) = Config.generateConfigs(
        projectConfig,
        maybeUserConfig,
        resolvedModules,
        escapeHatch
      )
      userDevcontainerStatus <- updateUserDevcontainer(
        devEnvPaths.userDevcontainerFile,
        userJson,
        maybeUserConfig.isDefined
      ).liftF[GenerateResult]
      sharedDevcontainerStatus <- Filesystem
        .updateFile(devEnvPaths.sharedDevcontainerFile, sharedJson)
        .liftF[GenerateResult]
    } yield GenerateResult.Success(
      userDevcontainerStatus,
      sharedDevcontainerStatus
    )
  }

  /** Checks if the existing devcontainer.json files match the expected content based on the current
    * configuration.
    *
    * This may be useful in CI/CD pipelines to ensure that the committed devcontainer files are
    * up-to-date with the project's configuration. To support the use case of CI checks running in
    * environments without user configuration, we allow the user-specific devcontainer file (which
    * is not checked in) to be absent if there is no user configuration.
    *
    * Uses the provided paths to locate the .devcontainer directory and the user's configuration
    * file.
    */
  def check(
      devcontainerDir: Path,
      userConfigPath: Path,
      modules: List[Module]
  ): Try[CheckResult] = withConditions {
    val devEnvPaths = Filesystem.resolveDevenvPaths(devcontainerDir)
    val userPaths   = Filesystem.resolveUserConfigPaths(userConfigPath)

    for {
      // stop if the devenv directory does not exist
      _ <- exitIf(
        !Files.exists(devEnvPaths.devenvFile),
        CheckResult.NotInitialized
      )
      projectConfig <- Config.loadProjectConfig(devEnvPaths.devenvFile).liftF
      // stop if the project config has not been configured
      _ <- exitIf(
        projectConfig.name == PLACEHOLDER_PROJECT_NAME,
        CheckResult.NotInitialized
      )
      resolvedModules <- Modules
        .resolveModules(projectConfig.modules, modules)
        .orExit(CheckResult.InvalidModules.apply)
      maybeUserConfig <- Config.loadUserConfig(userPaths.devenvConf).liftF
      escapeHatch     <- Config.loadEscapeHatch(devEnvPaths.escapeHatch).liftF
      (expectedUserJson, expectedSharedJson) = Config.generateConfigs(
        projectConfig,
        maybeUserConfig,
        resolvedModules,
        escapeHatch
      )
      actualUserJson <- Filesystem
        .readFile(devEnvPaths.userDevcontainerFile)
        .map(Some(_))
        .recover { case _: NoSuchFileException => None }
        .liftF[CheckResult]
      actualSharedJson <- Filesystem
        .readFile(devEnvPaths.sharedDevcontainerFile)
        .recover { case _ => "" }
        .liftF[CheckResult]
    } yield Config.compareDevcontainerFiles(
      expectedUserJson,
      actualUserJson,
      expectedSharedJson,
      actualSharedJson,
      devcontainerDir,
      maybeUserConfig.isDefined
    )
  }

  private def updateUserDevcontainer(
      path: Path,
      json: String,
      userConfigExists: Boolean
  ): Try[UserDevcontainerStatus] =
    if (userConfigExists) {
      Filesystem.updateFile(path, json).map(UserDevcontainerStatus.Written(_))
    } else if (Files.exists(path)) {
      Filesystem.updateFile(path, json).map(_ => UserDevcontainerStatus.UpdatedWithoutUserConfig)
    } else {
      Success(UserDevcontainerStatus.Skipped)
    }
}
