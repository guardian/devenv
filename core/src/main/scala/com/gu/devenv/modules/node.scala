package com.gu.devenv.modules

import com.gu.devenv.modules.Modules.{Module, ModuleAdoption, ModuleContribution}
import com.gu.devenv.{Command, Mount, Plugins}

import scala.util.Try

/** Provides IDE plugins and a container-only node_modules for Node.js development. */
private[modules] def nodeLang: Try[Module] =
  for {
    encodedOnCreateScript <- Command.fromResourceScript("nodeOnCreateCommand.sh")
  } yield Module(
    name = "node",
    summary = "Add IDE plugins and a container-only node_modules for Node.js development",
    adoption = ModuleAdoption.OptIn,
    contribution = ModuleContribution(
      plugins = Plugins(
        intellij = List("NodeJS"),
        vscode = List() // VS Code has built-in Node.js support
      ),
      onCreateCommands = List(encodedOnCreateScript),
      mounts = List(
        Mount.ExplicitMount(
          source = "${devcontainerId}-node_modules",
          target = "${containerWorkspaceFolder}/node_modules",
          `type` = "volume"
        )
      )
    )
  )
