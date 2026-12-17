package com.gu.devenv

import com.gu.devenv.modules.Modules
import com.gu.devenv.modules.Modules.ResolvedModules
import io.circe.generic.extras.Configuration
import io.circe.generic.extras.auto.*
import io.circe.syntax.*
import io.circe.yaml.scalayaml.parser
import io.circe.{Decoder, Json, JsonObject}

import java.nio.file.Path
import scala.util.Try

object Config {
  given Configuration = Configuration.default.withDefaults

  private[devenv] val fixedImage      = "mcr.microsoft.com/devcontainers/base:ubuntu26.04"
  private[devenv] val fixedRemoteUser = "vscode"

  /** `image` and `RemoteUser` are fixed until we have a requirement to support other values.
    *
    * The `remoteUser` must match a user id provided by the image.
    */
  private[devenv] val fixedConfig = JsonObject(
    "image"      -> fixedImage.asJson,
    "remoteUser" -> fixedRemoteUser.asJson
  )

  def loadProjectConfig(path: Path): Try[ProjectConfig] =
    for {
      configStr <- Filesystem.readFile(path)
      config    <- parseProjectConfig(configStr)
    } yield config

  def loadUserConfig(path: Path): Try[Option[UserConfig]] =
    Filesystem
      .readFile(path)
      .flatMap(parseUserConfig)
      .map(Some(_))
      .recover { case _: java.nio.file.NoSuchFileException =>
        // It's ok if the user config file doesn't exist
        None
      }

  def loadEscapeHatch(path: Path): Try[Option[Json]] =
    Filesystem
      .readFile(path)
      .flatMap(s => io.circe.parser.parse(s).toTry)
      .map(Some(_))
      .recover { case _: java.nio.file.NoSuchFileException =>
        // It's ok if the escape hatch file doesn't exist, but not if it's broken
        None
      }

  def parseProjectConfig(contents: String): Try[ProjectConfig] =
    for {
      json          <- parser.parse(contents).toTry
      projectConfig <- json.as[ProjectConfig].toTry
    } yield projectConfig

  def parseUserConfig(contents: String): Try[UserConfig] =
    if (yamlIsEmpty(contents)) {
      scala.util.Success(UserConfig.empty)
    } else {
      for {
        json       <- parser.parse(contents).toTry
        userConfig <- json.as[UserConfig].toTry
      } yield userConfig
    }

  def mergeConfigs(
      projectConfig: ProjectConfig,
      maybeUserConfig: Option[UserConfig]
  ): ProjectConfig = {
    // fetch the user's configured items so they can be added to the project config
    val mergedPlugins =
      applyPlugins(projectConfig.plugins, maybeUserConfig.flatMap(_.plugins))

    val mergedMounts =
      applyMounts(projectConfig.mounts, maybeUserConfig.map(_.mounts))

    val dotfilesCommands = maybeUserConfig
      .flatMap(_.dotfiles)
      .map(applyDotfiles)
      .getOrElse(Nil)

    projectConfig.copy(
      plugins = mergedPlugins,
      postCreateCommand = dotfilesCommands ++ projectConfig.postCreateCommand,
      mounts = mergedMounts
    )
  }

  def configAsJson(projectConfig: ProjectConfig, modules: ResolvedModules): Json = {
    // Start by applying requested modules, then put explicit configuration on top of that
    val config         = Modules.applyModules(projectConfig, modules)
    val customizations = JsonObject(
      "vscode" -> Json.obj(
        "extensions" -> config.plugins.vscode.asJson
      ),
      "jetbrains" -> Json.obj(
        "plugins" -> config.plugins.intellij.asJson
      )
    )

    val commands = JsonObject.fromIterable(
      List(
        "onCreateCommand" -> combineCommands(
          config.onCreateCommand,
          s"/var/log/$onCreateLogName"
        ),
        "postCreateCommand" -> combineCommands(
          config.postCreateCommand,
          s"/var/log/$postCreateLogName",
          trailingCommands = List(Command.renderCompletionMessage)
        ),
        "postStartCommand" -> combineCommands(
          config.postStartCommand,
          s"/var/log/$postStartLogName"
        )
      ).collect { case (key, Some(value)) =>
        key -> Json.fromString(value)
      }
    )

    val baseConfig = fixedConfig deepMerge JsonObject(
      "name"           -> config.name.asJson,
      "customizations" -> customizations.asJson,
      "forwardPorts"   -> config.forwardPorts.asJson
    )

    // Add optional fields if they exist
    val withFeatures = if (config.features.nonEmpty) {
      baseConfig.add("features", config.features.asJson)
    } else baseConfig

    val withMounts = if (config.mounts.nonEmpty) {
      withFeatures.add("mounts", config.mounts.asJson)
    } else withFeatures

    val withContainerEnv = if (config.containerEnv.nonEmpty) {
      withMounts.add("containerEnv", envListToJson(config.containerEnv))
    } else withMounts

    val withRemoteEnv = if (config.remoteEnv.nonEmpty) {
      withContainerEnv.add("remoteEnv", envListToJson(config.remoteEnv))
    } else withContainerEnv

    val withCapAdd = if (config.capAdd.nonEmpty) {
      withRemoteEnv.add("capAdd", config.capAdd.asJson)
    } else withRemoteEnv

    val withSecurityOpt = if (config.securityOpt.nonEmpty) {
      withCapAdd.add("securityOpt", config.securityOpt.asJson)
    } else withCapAdd

    val withRunArgs = withSecurityOpt.add("runArgs", withDefaultShmSize(config.runArgs).asJson)

    commands.deepMerge(withRunArgs).asJson
  }

  private[devenv] val defaultShmSize = "512m"

  /** Adds a default `--shm-size` run argument unless the project already sets one. Docker's own
    * default of 64MB is too small for tools such as headless browsers.
    */
  private[devenv] def withDefaultShmSize(runArgs: List[String]): List[String] = {
    val hasShmSize = runArgs.exists(arg => arg == "--shm-size" || arg.startsWith("--shm-size="))
    if (hasShmSize) runArgs else runArgs :+ s"--shm-size=$defaultShmSize"
  }

  def generateConfigs(
      projectConfig: ProjectConfig,
      maybeUserConfig: Option[UserConfig],
      modules: ResolvedModules,
      escapeHatch: Option[Json]
  ): Try[(String, String)] = {
    val mergedUserConfig   = Config.mergeConfigs(projectConfig, maybeUserConfig)
    val userJson           = Config.configAsJson(mergedUserConfig, modules)
    val sharedJson         = Config.configAsJson(projectConfig, modules)
    val resolvedUserJson   = escapeHatch.fold(userJson)(userJson.deepMerge)
    val resolvedSharedJson = escapeHatch.fold(sharedJson)(sharedJson.deepMerge)
    for {
      finalUserJson   <- Config.postProcessing(resolvedUserJson)
      finalSharedJson <- Config.postProcessing(resolvedSharedJson)
    } yield (finalUserJson.spaces2, finalSharedJson.spaces2)
  }

  private[devenv] def postProcessing(json: Json): Try[Json] =
    injectDockerPullIntoInitializeCommand(json).toTry

  /** This uses the resolved image id and also the resolved `initializeCommand` properties, which
    * may have been escaped hatched by the user in a number of different ways.
    */
  private[devenv] def injectDockerPullIntoInitializeCommand(json: Json): Decoder.Result[Json] =
    for {
      image             <- json.hcursor.downField("image").as[String]
      initializeCommand <- json.hcursor.downField("initializeCommand").as[Option[LifecycleCommand]]
    } yield json.deepMerge(
      Json.obj("initializeCommand" -> appendCommand(initializeCommand, pullImageCommand(image)))
    )

  /** The intended behaviour is for docker pull to not block a dev container build if it fails, so
    * we absorb the exit code (error messages from docker pull remain in the logs).
    *
    * Whatever the value of this string is, it will be printed verbatim in the logs, so we will be
    * able to see clearly which image was pulled and any error or warnings.
    */
  private[devenv] def pullImageCommand(image: String): String =
    s"docker pull $image || true"

  /** The types the devcontainer spec allows for lifecycle commands, such as `initializeCommand`.
    *
    * See https://github.com/devcontainers/spec/blob/main/schemas/devContainer.base.schema.json
    */
  private type LifecycleCommand = String | List[String] | JsonObject

  private given Decoder[LifecycleCommand] =
    Decoder[String]
      .map[LifecycleCommand](identity)
      .or(Decoder[List[String]].map[LifecycleCommand](identity))
      .or(Decoder[JsonObject].map[LifecycleCommand](identity))

  /** We want to run the docker pull in addition to any commands specified by the user in the escape
    * hatch, so we always append the command.
    */
  private def appendCommand(existing: Option[LifecycleCommand], command: String): Json =
    existing match {
      case None                   => Json.fromString(command)
      case Some(existing: String) =>
        Json.obj("escapeHatch" -> existing.asJson, "pullImage" -> Json.fromString(command))
      case Some(existing: List[String]) =>
        Json.obj("escapeHatch" -> existing.asJson, "pullImage" -> Json.fromString(command))
      case Some(existing: JsonObject) => existing.add("pullImage", Json.fromString(command)).asJson
    }

  /** Compares the expected devcontainer.json content with the actual discovered content.
    *
    * If user configuration is present, the user devcontainer file must match the expected content.
    * Otherwise, we allow a missing (or empty) user devcontainer file.
    */
  def compareDevcontainerFiles(
      expectedUserJson: String,
      actualUserJson: Option[String], // None if the file is missing
      expectedSharedJson: String,
      actualSharedJson: String,
      devcontainerDir: Path,
      userConfigExists: Boolean
  ): CheckResult = {
    val userDevcontainerPath   = s"${devcontainerDir.getFileName}/user/devcontainer.json"
    val sharedDevcontainerPath = s"${devcontainerDir.getFileName}/shared/devcontainer.json"

    /** we allow the user devcontainer file to be missing if there is no user configuration and the
      * actual user devcontainer file is empty or missing
      */
    val userConfigNeedsChecking = userConfigExists || actualUserJson.exists(_.trim.nonEmpty)

    val userMismatch = Option.when(
      userConfigNeedsChecking && !actualUserJson.contains(expectedUserJson)
    ) {
      FileDiff(userDevcontainerPath, expected = expectedUserJson, actual = actualUserJson)
    }
    val sharedMismatch = Option.when(expectedSharedJson != actualSharedJson) {
      FileDiff(
        sharedDevcontainerPath,
        expected = expectedSharedJson,
        actual = Some(actualSharedJson)
      )
    }

    (userMismatch, sharedMismatch) match {
      case (None, None) =>
        CheckResult.Match(
          userPath = Option.when(actualUserJson.isDefined)(userDevcontainerPath),
          sharedPath = sharedDevcontainerPath
        )
      case _ =>
        CheckResult.Mismatch(
          userMismatch,
          sharedMismatch,
          userDevcontainerPath,
          sharedDevcontainerPath
        )
    }
  }

  /** Combines configured lifecycle commands into one shell command.
    *
    * Trailing commands run after the configured commands without per-command setup logging and
    * "rendering". This supports lifecycle-level actions such as reporting that setup has finished.
    */
  private[devenv] def combineCommands(
      commands: List[Command],
      logFile: String,
      trailingCommands: List[String] = Nil
  ): Option[String] =
    if (commands.isEmpty && trailingCommands.isEmpty) None
    else {
      val renderedCommands = commands.map(Command.renderCommandWithLogging)
      val all              = (renderedCommands ++ trailingCommands).mkString(" && ")
      Some(s"($all) 2>&1 | sudo tee $logFile")
    }

  private def envListToJson(envList: List[Env]): Json =
    Json.obj(
      envList.map(env => env.name -> Json.fromString(env.value))*
    )

  /** Parsing an empty YAML file throws an exception, but an empty YAML file is valid and should
    * result in an empty configuration. We check for empty contents here.
    */
  private def yamlIsEmpty(text: String): Boolean =
    text.linesIterator
      .map(_.trim)
      .filter(_.nonEmpty)
      .forall(_.startsWith("#"))

  private def applyPlugins(
      projectPlugins: Plugins,
      userPlugins: Option[Plugins]
  ): Plugins =
    Plugins(
      intellij = (projectPlugins.intellij ++ userPlugins.fold(Nil)(_.intellij)).distinct,
      vscode = (projectPlugins.vscode ++ userPlugins.fold(Nil)(_.vscode)).distinct
    )

  private def applyMounts(mounts: List[Mount], maybeMounts: Option[List[Mount]]): List[Mount] =
    mounts ++ maybeMounts.getOrElse(Nil)

  private def applyDotfiles(dotfiles: Dotfiles): List[Command] = {
    val cloneCommand = Command(
      s"git clone ${dotfiles.repository} ${dotfiles.targetPath}",
      ".",
      Some("clone")
    )
    val installCommand = Command(
      dotfiles.installCommand,
      dotfiles.targetPath,
      Some("dotfiles")
    )
    List(cloneCommand, installCommand)
  }

  private[devenv] val postStartLogName  = "post-start.log"
  private[devenv] val onCreateLogName   = "on-create.log"
  private[devenv] val postCreateLogName = "post-create.log"

}
