# Configuration Reference

This document provides detailed specifications for the project and user configuration files used by devenv.

## Overview

**Project config**: `.devcontainer/devenv.yaml` - Project-specific settings (image, ports, IDE plugins, commands).
Checked into version control.

**User config**: `~/.config/devenv/devenv.yaml` - Personal preferences (dotfiles, additional IDE plugins). Merged with
project config for the user-specific devcontainer.

**Escape Hatch**: `.devcontainer/escapehatch.json` - Final overrides to allow projects to merge in devcontainer.json
content that devenv does not support.

Two devcontainer files are generated:

- `.devcontainer/user/devcontainer.json` - Merged config with your personal settings
- `.devcontainer/shared/devcontainer.json` - Project-only config for team use

Your user-specific file is excluded from the Git repository with a .gitignore entry. The general project file can be
checked in to provide a project environment for cloud-based editors.

## Project Configuration Spec

The project config (`.devcontainer/devenv.yaml`) supports the following fields:

| Field                 | Description                                                                                     | Default |
|-----------------------|-------------------------------------------------------------------------------------------------|---------|
| `name`                | Project name, used as the devcontainer name (required)                                          | -       |
| `modules`             | List of module names to enable (see Modules section)                                            | `[]`    |
| `forwardPorts`        | Port forwarding config, either as integer (maps same port) or `"hostPort:containerPort"` string | `[]`    |
| `remoteEnv`           | Environment variables set in the remote/container environment                                   | `[]`    |
| `containerEnv`        | Environment variables set at container creation time                                            | `[]`    |
| `plugins`             | IDE plugins to install (`intellij`: list of plugin IDs, `vscode`: list of extension IDs)        | `{}`    |
| `mounts`              | Volume mounts, either as Docker mount strings or objects with `source`, `target`, and `type`    | `[]`    |
| `postCreateCommand`   | Commands to run once after container creation                                                   | `[]`    |
| `postStartCommand`    | Commands to run each time the container starts                                                  | `[]`    |
| `features`            | Dev Container features to enable (as key-value pairs)                                           | `{}`    |
| `updateRemoteUserUID` | Whether to update remote user's UID to match host                                               | `true`  |
| `capAdd`              | Linux capabilities to add to the container (use with caution)                                   | `[]`    |
| `securityOpt`         | Security options for the container (use with caution)                                           | `[]`    |
| `runArgs`             | Extra switches for container generation                                                         | `[]`    |

Containers get 512MB of shared memory (`/dev/shm`) by default, because Docker's own default of 64MB is too small for
tools such as headless browsers. Devenv does this by adding `--shm-size=512m` to the generated `runArgs`. A project can
choose a different size by adding its own `--shm-size` switch to `runArgs`, in which case devenv leaves the project's
`runArgs` unchanged. Setting `runArgs` in the escape hatch replaces the whole list, including the default.

Devenv also sets `initializeCommand` to run `docker pull <image>` on the host before the container is created, so the
container uses an up-to-date image. If the pull fails, for example when offline, the locally cached image is used. See
[`initializeCommand` Handling](#initializecommand-handling) for how this interacts with escape hatch overrides.

Apart from shared memory, containers use the container runtime's default resource allocation unless the project
explicitly sets resource limits through `runArgs` or the escape hatch. With Docker Desktop, containers share the CPU
and memory allocated to Docker Desktop in its Resources settings.

### Example

```yaml
name: my-project
modules:
  - mise
forwardPorts:
  - 3000
  - "8080:80"
remoteEnv:
  - name: DEBUG
    value: "true"
plugins:
  intellij:
    - org.intellij.scala
  vscode:
    - scala-lang.scala
mounts:
  - "source=${localWorkspaceFolder}/.cache,target=/home/vscode/.cache,type=bind"
postCreateCommand:
  - cmd: "npm install"
    workingDirectory: "/workspaces/my-project"
```

## User Configuration Spec

The user config (`~/.config/devenv/devenv.yaml`) supports the following (optional) settings:

| Field           | Description                                                                                                                   | Default |
|-----------------|-------------------------------------------------------------------------------------------------------------------------------|---------|
| `plugins`       | Personal IDE plugins (same structure as project config: `intellij` and `vscode` lists)                                        | []      |
| `dotfiles`      | Dotfiles repository configuration (see below)                                                                                 | []      |
| `mounts`*       | Personal volume mounts (same structure as project config: Docker mount strings or objects with `source`, `target` and `type`) | []      |

\* Note that file mounts can be dangerous! When you use this option, any files or directories will be made available in every devcontainer you launch. Avoid using this option where there are alternatives, and never mount files containing secrets.

### Dotfiles Configuration

The `dotfiles` field allows you to specify a GitHub repository containing your personal dotfiles to be cloned and
installed into the devcontainer. All three fields are required.  
The dotfiles setup runs after project/container setup
to avoid interfering with shared configuration. The repository is cloned into the container at the specified path and
the `installCommand` is executed from there.

| Field            | Description                                                             |
|------------------|-------------------------------------------------------------------------|
| `repository`     | Full GitHub repository URL (eg. `https://github.com/username/dotfiles`) |
| `targetPath`     | Path where dotfiles will be cloned in the container                     |
| `installCommand` | Script to run for installation (executed from `targetPath`)             |

### Example

```yaml
plugins:
  vscode:
    - usernamehw.errorlens
    - eamodio.gitlens
dotfiles:
  repository: "https://github.com/username/dotfiles"
  targetPath: "~/dotfiles"
  installCommand: "./install.sh"
```

## Escape Hatch Spec

Literally any valid json. Devenv does not validate content, only structure. You could use this, for example, to
specify a different image and matching file:

```
{ 
  "image": "your special image",
  "remoteUser": "your special user"
}
```

Or to override with a build pointing at a local Dockerfile at `.devcontainer/user/Dockerfile`:

```
{
  "name": "My Dev Container",
  "build": {
    "dockerfile": "Dockerfile",
  },
  "remoteUser": "root"
}
```

That Dockerfile could then specify any base image and manipulate it as desired.

### `initializeCommand` Handling

Devenv treats `initializeCommand` differently from other properties. It uses it to run `docker pull <image>` on the
host before the container build. This means that rebuilding a container picks up the latest version of the image,
which makes it a practical way to get security updates in a container. The `docker pull` call is not blocking, however. If 
it fails, the build will proceed using a locally cached image.

When you use the escape hatch:

- If you override `image`, devenv pulls your image instead of the default.
- If you set `initializeCommand`, your command and the `docker pull` both run, in parallel.
- If you set an invalid `initializeCommand`, `devenv generate` will fail.

## Modules

Modules are pre-configured bundles of features, plugins, and commands that can be enabled in your project config.
They're included in the default `.devenv` template and can be disabled by commenting them out or removing them from the
list.

### Available Modules

- **`mise`** - Installs and configures [mise](https://mise.jdx.dev/) for version management of languages and tools.
  Enabled by default.
- **`github-copilot`** - Sets up [GitHub Copilot](https://github.com/features/copilot) and supporting tooling for both IDE and CLI use. 
  Enabled by default. 
  Requires the `mise` module.
    - Adds the Copilot plugins for VS Code and IntelliJ and 
    - Installs the GitHub CLI (`gh`) and GitHub Copilot CLI (`copilot`) via mise
    - Clones [Agentsy](https://github.com/guardian/agentsy) from its public `main` branch to `~/agentsy` and installs its CLI tool. 
      Checkouts with the expected Git remote are updated with a fast-forward-only pull when the 
      container is rebuilt; other existing paths are left unchanged.
- **`docker-in-docker`** - Enables running Docker containers within the devcontainer. Uses an isolated Docker daemon (
  not host socket) with minimal capabilities for better security. Disabled by default.
    - Image storage is ephemeral (lost on container rebuild)
    - Containers run inside the devcontainer, not directly on host network
    - Use `docker run -p 8080:8080` then access via devcontainer's forwarded ports
- **`scala`** - Adds IDE plugins for Scala development (Scala plugin for both VS Code and IntelliJ) _and_ mounts docker
  volumes to provide persistent ivy and coursier caches. Disabled by default.
- **`node`** - Adds IDE plugins for Node.js development (IntelliJ only; VS Code has built-in support). Disabled by
  default.

### Example

```yaml
# In .devcontainer/devenv.yaml
modules:
  - mise
  - github-copilot  # Sets up GitHub Copilot (IDE + CLI) and supporting tooling
  - scala  # Enable Scala IDE plugins
  # - node  # Enable Node.js IDE plugins (if needed)
  # - docker-in-docker  # Enable Docker-in-Docker (if needed)
```

To enable docker-in-docker or other modules, uncomment them:

```yaml
modules:
  - mise
  - github-copilot
  - scala
  # - node
  - docker-in-docker  # Now enabled
```

### Adding a new module

See the [Adding a Module](contributing/adding-a-module.md) guide for a full walkthrough of how to
implement, test and document a new built-in module.
