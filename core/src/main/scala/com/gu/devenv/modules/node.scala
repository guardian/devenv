package com.gu.devenv.modules

import com.gu.devenv.modules.Modules.{Module, ModuleAdoption, ModuleContribution}
import com.gu.devenv.{Command, Env, Mount, Plugins}

import scala.util.Try

/** Installs Node.js with mise, plus IDE plugins and a container-only node_modules. */
private[modules] def nodeLang: Try[Module] =
  for {
    encodedOnCreateScript <- Command.fromResourceScript("nodeOnCreateCommand.sh")
  } yield Module(
    name = "node",
    summary = "Install Node.js with mise, plus IDE plugins and a container-only node_modules",
    adoption = ModuleAdoption.OptIn,
    contribution = ModuleContribution(
      plugins = Plugins(
        intellij = List("NodeJS"),
        vscode = List() // VS Code has built-in Node.js support
      ),
      // mise ignores .nvmrc, .fnmrc, etc version files unless this is set
      containerEnv = List(Env("MISE_IDIOMATIC_VERSION_FILE_ENABLE_TOOLS", "node")),
      onCreateCommands = List(encodedOnCreateScript),
      mounts = List(
        Mount.ExplicitMount(
          source = "${devcontainerId}-node_modules",
          target = "${containerWorkspaceFolder}/node_modules",
          `type` = "volume"
        )
      )
    ),
    dependsOn = Set("mise")
  )
