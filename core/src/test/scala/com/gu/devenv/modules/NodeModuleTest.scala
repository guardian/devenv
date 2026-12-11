package com.gu.devenv.modules

import com.gu.devenv.Mount
import org.scalatest.TryValues
import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.should.Matchers

class NodeModuleTest extends AnyFreeSpec with Matchers with TryValues {
  "node module" - {
    "should construct successfully" in {
      nodeLang.success.value.name shouldBe "node"
    }

    "should register one onCreateCommand and no postCreateCommands" in {
      val module = nodeLang.success.value
      module.contribution.onCreateCommands should have size 1
      module.contribution.postCreateCommands should have size 0
    }

    "should mount a volume over the workspace's node_modules that is unique to the container" in {
      nodeLang.success.value.contribution.mounts shouldBe List(
        Mount.ExplicitMount(
          source = "${devcontainerId}-node_modules",
          target = "${containerWorkspaceFolder}/node_modules",
          `type` = "volume"
        )
      )
    }
  }

  "builtInModules" - {
    "should include the node module" in {
      val modules = Modules.builtInModules(Modules.ModuleConfig("test-mount-key")).success.value
      modules should contain(nodeLang.success.value)
    }
  }
}
