# devenv jobs to be done

This document lists the jobs that people use devenv for, and the steps that VS Code and IntelliJ users take to do each one. It's for comparing the two IDEs, so that we can understand the trade-offs in devenv's architecture and features. It doesn't cover maintaining devenv itself or rolling releases out across the organisation.

The jobs are in two sections:

- [Setup and maintenance jobs](#setup-and-maintenance-jobs): setting up and looking after a repository's dev container, and your personal preferences.
- [Development jobs](#development-jobs): working on a repository in a dev container.

Each job has an ID so that it can be referred to in reviews, issues and PRs. The steps come from the docs in this repository, unless they're marked:

- **(not in our docs)**: how the IDE generally behaves, which our docs don't describe yet.
- **To check**: something we're unsure of and need to try.

## Main differences between the IDEs

| | VS Code | IntelliJ |
|-|---------|----------|
| Personal setup with no source on the laptop ([D1](#d1-start-working-in-a-repository), route B) | No documented route. A volume clone only sees the committed shared config. | Supported. IntelliJ creates the container from your local, personalised devcontainer.json and clones the source inside it. |
| Size of the IDE backend that runs in the container | 71MB | 1.5GB, which isn't resumable, with a 60-second connection timeout |
| Coming back to a repository ([D2](#d2-come-back-to-a-repository)) | File > Open Recent or the Remote Explorer (not in our docs) | The Services tool window |
| Plugins ([S3](#s3-customise-my-dev-container)) | devenv writes `customizations.vscode.extensions` | devenv writes `customizations.jetbrains.plugins` |
| Personal setup without devenv | VS Code has its own settings for dotfiles and default extensions, which apply to every container (not in our docs) | To check |
| Known problems | A closed project reuses its existing container when it's reopened | Restarting the container outside the IDE can freeze IntelliJ |

## Setup and maintenance jobs

### S1: Set up dev containers in a repository that doesn't have them

> When a repository doesn't have dev containers, I want to add them, so that everyone can work on it in a container.

Steps for both IDEs ([README](../README.md#onboarding-a-new-project)):

1. Add `github:guardian/devenv <version>` to `.tool-versions`, and run `mise install`.
2. Run `devenv init`, which creates the `.devcontainer` directory and a template `devenv.yaml`.
3. Edit `.devcontainer/devenv.yaml`. Set `name`, because `devenv generate` won't run until you change it from the placeholder, and choose modules, ports and commands ([configuration](configuration.md#project-configuration-spec)).
4. Run `devenv generate`.
5. Try the container in your IDE. Configured `devenv.yaml` with necessary modules, ports, etc until application is working.
6. Raise a PR with `.tool-versions` and the `.devcontainer` directory. `.devcontainer/user/` is left out by the `.gitignore` that `devenv init` creates.

Risks:

- The onboarding steps don't ask the maintainer to try the container in both IDEs, so a config may only ever have been tested in one. For example, a VS Code user may forget to add the app's ports to `forwardPorts` in `devenv.yaml` and not notice, because VS Code forwards ports automatically when an app starts listening (not in our docs). IntelliJ users then get a broken experience, and have to fix the config themselves.

### S2: Change a repository's dev container

> When the project needs a new tool, port or setting, I want to change its dev container, so that everyone working on it gets the change.

Steps for both IDEs:

1. Edit `.devcontainer/devenv.yaml`. For devcontainer settings that devenv doesn't support, use the escape hatch ([configuration](configuration.md#escape-hatch-spec)).
2. Run `devenv generate`.
3. Rebuild the container to try the change.
4. Raise a PR with `devenv.yaml` and `.devcontainer/shared/devcontainer.json`.

Open question:

- IntelliJ builds the container from the copy of the config on the host machine. How can we run `devenv generate` to update the user devcontainer.json? Inside the container there is no access to the ~/..../devenv.yaml, so it's not possible? It has to be done from the host`

### S3: Customise my dev container

> When I work in dev containers, I want the devcontainer and IDE to be configured to my liking

Your personal configuration is in `~/.config/devenv/devenv.yaml` ([configuration](configuration.md#user-configuration-spec)). `devenv generate` combines it with the repository's configuration to write `.devcontainer/user/devcontainer.json`, which is left out of Git. The shared devcontainer.json doesn't include your personal configuration, so it only applies in routes A and B in [D1](#d1-start-working-in-a-repository).

| Setting    | What it does |
|------------|--------------|
| `plugins`  | Adds your VS Code extensions (`plugins.vscode`) and IntelliJ plugins (`plugins.intellij`) to the repository's plugins. devenv removes duplicates. Plugins have to be installed in the part of the IDE that runs in the container, so the plugins in your laptop's IDE aren't there automatically (not in our docs). |
| `dotfiles` | Clones your dotfiles repository into the container when it's created, and runs its install command. |
| `mounts`   | Makes files or directories from your laptop available in the container. |

Steps for both IDEs, whether you're setting things up for the first time or changing them:

1. Create or edit `~/.config/devenv/devenv.yaml`.
2. Run `devenv generate` in each repository. Each one needs its `.devcontainer` directory on your laptop.
3. Rebuild each container.

Trade-offs:

- This presents a unified way of customising IDEs, but does not take advantage of VS Code's dotfiles and extensions settings. Tagged with [microsoft/vscode#317971](https://github.com/microsoft/vscode/issues/317971#issuecomment-7817359523), it prevents VS Code users from using clone, they must use mount.
- devenv installs dotfiles with a `postCreateCommand`, so they work the same way in both IDEs.
- Mounts make files from your laptop available in every container, so the docs warn against them.
- Nothing tells you which repositories are out of date after you change your personal configuration, until you run `devenv check` or `devenv generate` in each one.
- If you used route B in [D1](#d1-start-working-in-a-repository) and deleted your local checkout, you need to get the repository's `.devcontainer` directory back before you can regenerate.

### S4: Stop a repository's dev container config from drifting

> When someone changes `devenv.yaml`, I want CI to fail if they haven't regenerated the devcontainer.json, so that the committed config always matches.

Steps for both IDEs: run `devenv check` in CI. It allows the user devcontainer.json to be missing when there's no personal configuration.

### S5: Upgrade devenv in a repository

> When a new devenv release comes out, I want to move the repository to it, so that it gets fixes and new modules.

Steps for both IDEs:

1. Run `devenv update` to find out whether there's a newer release. It prints instructions, but doesn't install anything.
2. Update the pin in `.tool-versions`, and run `mise install`.
3. Read the release notes, and make any changes they describe.
4. Run `devenv generate`.
5. Raise a PR.

The [rollout](../rollout/README.md) raises these PRs automatically across the organisation.

Trade-offs:

- There's no documented manual path.

### S6: Install security updates

> When the base image gets security updates, I want my containers to use them, so that I'm not working in a container with known vulnerabilities.

Steps for both IDEs:

1. On your laptop, pull the image that devenv uses for every container: `docker pull mcr.microsoft.com/devcontainers/base:ubuntu26.04`. If a repository sets a different image in its escape hatch, pull that one too.
2. Rebuild every container.

Risks:

- Nothing tells you when a new image is available, so containers can keep running an out-of-date image until you remember to do this.

## Development jobs

### D1: Start working in a repository

> When I start work on a repository that has dev containers set up, I want to open it in a container, so that I can work on it without running its code on my laptop.

There are three routes:

| Route | Personal setup | Source on your laptop | Needs devenv on your laptop | VS Code | IntelliJ |
|-------|----------------|-----------------------|-----------------------------|---------|----------|
| A: Mount a local checkout | Yes | Yes | Yes | Documented | Documented |
| B: Clone inside the container, with your personal setup | Yes | No | Yes | No documented route | Documented |
| C: Clone inside the container, with the shared config | No | No | No | Documented | Documented |

#### Route A: Mount a local checkout

Steps for both IDEs:

1. Clone the repository.
2. Install devenv at the repository's pinned version, for example with `mise install`.
3. Run `devenv generate`, which writes `.devcontainer/user/devcontainer.json` using your personal preferences.

| VS Code ([guide](containerised-development/containerised-development-in-vscode.md#clone-outside-container)) | IntelliJ ([guide](containerised-development/containerised-development-in-intellij.md#clone-outside-container)) |
|---------|----------|
| 4. Open the folder. | 4. Open the project. |
| 5. Accept the prompt to reopen in a container. | 5. Open `.devcontainer/user/devcontainer.json`. |
| 6. Choose `.devcontainer/user/devcontainer.json` from the drop-down in the header bar. | 6. Click the dev container icon in the gutter, and choose "Create Dev Container and Mount Sources". |

#### Route B: Clone inside the container, with your personal setup

This keeps the source off your laptop, which is the main reason for using containers ([rationale](containerised-development/containerised-development.md#rationale)).

Steps for both IDEs:

1. Get the repository's `.devcontainer/devenv.yaml`, either by cloning the repository or by downloading only that file with the [minimal bootstrap](containerised-development/containerised-development-minimal.md).
2. Run `devenv generate`.

| VS Code | IntelliJ ([guide](containerised-development/containerised-development-in-intellij.md#clone-outside-container)) |
|---------|----------|
| There is no documented route. | 3. Open `.devcontainer/user/devcontainer.json`. |
| "Clone Repository in Container Volume" uses the config committed to the repository, so it only gets the shared config (route C). | 4. Click the dev container icon in the gutter, and choose "Create Dev Container and Clone Sources". |
| The minimal bootstrap says to open the folder in VS Code. That mounts the folder in the container, so a clone into the workspace would put the source back on your laptop. **To check.** | 5. Delete the local checkout, if you made one. |
| VS Code's own `dotfiles.*` and `dev.containers.defaultExtensions` settings could give route C your dotfiles and extensions, but not your devenv mounts (not in our docs). | |

#### Route C: Clone inside the container, with the shared config

| VS Code ([guide](containerised-development/containerised-development-in-vscode.md#clone-inside-container)) | IntelliJ ([guide](containerised-development/containerised-development-in-intellij.md#clone-inside-container)) |
|---------|----------|
| 1. Run "Dev Containers: Clone Repository in Container Volume" from the command palette. | 1. On the welcome screen, start a new dev container from the Git repository ([JetBrains docs](https://www.jetbrains.com/help/idea/start-dev-container-from-welcome-screen.html)). |
| 2. Enter the repository URL. | 2. Enter the repository URL and branch. |
| 3. Choose the shared config, if VS Code asks which one to use (not in our docs). | 3. Enter the path to the config, `.devcontainer/shared/devcontainer.json`. |

Trade-offs:

- Route B is the biggest difference between the IDEs. IntelliJ separates where the container's config comes from (your laptop) from where the source comes from (Git). VS Code's volume clone takes both from Git.
- Routes A and B need devenv on your laptop. Route C doesn't, because the shared devcontainer.json is committed.
- In routes B and C, the source is in a Docker volume, so deleting the volume deletes any work you haven't pushed.
- IntelliJ's first start is much slower, because of the size of its backend.
- The minimal bootstrap only gives macOS commands.

### D2: Come back to a repository

> When I return to a repository, I want to get back into its container, so that I can carry on where I left off.

| VS Code | IntelliJ |
|---------|----------|
| Choose the repository from File > Open Recent, where it's labelled `[Dev Container]`, or from the Remote Explorer in the sidebar (not in our docs). | Open the project, and reopen the container from the Services tool window ([containerised development](containerised-development/containerised-development.md#when-finished)). |
| File > Open doesn't work for routes B and C, because it browses your laptop's disk and the source is in a Docker volume. | The welcome screen may also list recent dev containers. **To check.** |

Trade-offs:

- In both IDEs, a reused volume may be on a different branch from the one you expect ([containerised development](containerised-development/containerised-development.md#volume-re-use)).
- Restarting the container outside IntelliJ can freeze it.

### D3: Pick up changes to a repository's dev container

> When someone changes the repository's `devenv.yaml` or devenv version, I want my container to match, so that I have the tools the project now needs.

| Route in D1 | Steps |
|-------------|-------|
| A (both IDEs) | Pull the changes, install the new devenv version if it changed, run `devenv generate`, and rebuild the container. |
| B (IntelliJ) | Update the copy of `.devcontainer` on your laptop as well as the source in the container, run `devenv generate`, and rebuild or recreate the container. **To check** which config a rebuild uses. |
| C (both IDEs) | Pull the changes inside the container and rebuild it. devenv isn't needed. |

Trade-offs:

- With your personal setup, you need devenv and a copy of the repository's config on your laptop, even when the source is in the container.

### D4: Use Git, GitHub and AWS inside the container

> When I work in the container, I want to use my Git, GitHub and AWS access, so that I can do my normal work without copying secrets into the container.

| Access | VS Code | IntelliJ |
|--------|---------|----------|
| Git over SSH | The IDE forwards your laptop's SSH agent. Add your key with `ssh-add` first. | Same as VS Code. |
| Git identity | VS Code copies your `.gitconfig` into the container (not in our docs). | **To check.** |
| GitHub token for mise | Set `GITHUB_TOKEN` on your laptop and pass it in with `containerEnv` in `devenv.yaml`. | Same as VS Code. |
| AWS | Paste temporary credentials into the IDE terminal. | Same as VS Code. |

Trade-offs:

- Shells opened with `docker exec` don't get the SSH agent in either IDE, so use the IDE's terminal.
- **To check:** whether an IDE started from the Dock or the Start menu sees a `GITHUB_TOKEN` exported in your shell.

### D5: Run the app and reach it from my browser

> When I run the app in the container, I want to reach it from my laptop's browser, so that I can test it.

Steps for both IDEs: the repository lists its ports in `forwardPorts`, and the IDE forwards them to your laptop.

| VS Code | IntelliJ |
|---------|----------|
| The Ports panel shows each port and where it's forwarded to (not in our docs). | **To check.** |

Trade-offs:

- In both IDEs, if a port is already in use on your laptop, the IDE quietly forwards it to a different port, which you can only find in the IDE ([containerised development](containerised-development/containerised-development.md#port-re-use)).

### D6: Find out why the container won't start or isn't responding

> When the container is slow or stuck, I want to see what's happening, so that I can fix it or decide to wait.

| VS Code | IntelliJ |
|---------|----------|
| Logs are in `/home/vscode/.vscode-server/data/logs/` inside the container. | Logs are in `/.jbdevcontainer/JetBrains/IntelliJIdea*/log/idea.log` inside the container. |
| Read them with `docker exec`, as described in the [guide](containerised-development/containerised-development-in-vscode.md#logging). | Read them with `docker exec`, as described in the [guide](containerised-development/containerised-development-in-intellij.md#logging). |

Trade-offs:

- In both IDEs, you can connect before `postCreateCommand` has finished, so tools such as Node may be missing at first. Setup has finished when the output shows "Setup complete - you can now open the development container in your IDE".
- IntelliJ times out after 60 seconds on slow connections. Retrying resumes the download.

### Development jobs that are the same in both IDEs

| ID | Job | How |
|----|-----|-----|
| D7 | Run Docker inside the container without exposing my laptop's Docker socket | `docker-in-docker` module |
| D8 | Let an AI agent work on the code without it reaching my laptop | The container, plus the `github-copilot` module, which adds Copilot to both IDEs and installs the Copilot CLI |

## Open questions

- Should a developer need devenv installed to get their personal setup, or should it be a tool for setup and maintenance only? See D1, D3 and S3.
- Is there a way to give VS Code users route B in D1? For example, devenv could set up VS Code's own dotfiles and extension settings, or we could document a workflow that clones into a volume with a local config.
- Are there jobs missing? For example, running several repositories or branches side by side.
- Should this document live in the repository, or is it only for this audit?
