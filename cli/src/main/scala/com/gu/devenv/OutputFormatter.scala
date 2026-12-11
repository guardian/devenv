package com.gu.devenv

import fansi.{Bold, Color, Str}

/** Formatting conventions:
  *   - Filenames/paths: Cyan
  *   - Commands: Bold Cyan
  *   - Status: Green (success), Light Gray (neutral), Dark Gray (muted), Red (error), Yellow
  *     (warning)
  *   - Secondary detail: Dim
  *   - Code snippets: Bold Green
  *   - Section headings: Bold White
  *   - Warning/Error headings: Bold Yellow / Bold Red
  *   - Dividers: Light Blue
  */
trait OutputFormatter {
  def render(value: Str): String

  final def filename(value: Str): Str       = Color.Cyan(value)
  final def link(value: Str): Str           = Color.Cyan(value)
  final def command(value: Str): Str        = Bold.On(Color.Cyan(value))
  final def emphasis(value: Str): Str       = Bold.On(value)
  final def success(value: Str): Str        = Color.Green(value)
  final def neutral(value: Str): Str        = Color.LightGray(value)
  final def muted(value: Str): Str          = Color.DarkGray(value)
  final def dim(value: Str): Str            = Bold.Faint(value)
  final def warning(value: Str): Str        = Color.Yellow(value)
  final def error(value: Str): Str          = Color.Red(value)
  final def validCode(value: Str): Str      = Bold.On(Color.Green(value))
  final def invalidCode(value: Str): Str    = Bold.On(Color.Red(value))
  final def sectionHeading(value: Str): Str = Bold.On(value)
  final def successHeading(value: Str): Str = Bold.On(Color.Green(value))
  final def warningHeading(value: Str): Str = Bold.On(Color.Yellow(value))
  final def errorHeading(value: Str): Str   = Bold.On(Color.Red(value))
  final def sectionDivider(value: Str): Str = Color.LightBlue(value)
  final def successDivider(value: Str): Str = Color.Green(value)
  final def warningDivider(value: Str): Str = Color.Yellow(value)
  final def errorDivider(value: Str): Str   = Color.Red(value)
}

object OutputFormatter {
  val coloured: OutputFormatter = new OutputFormatter {
    override def render(value: Str): String = value.render
  }

  val plain: OutputFormatter = new OutputFormatter {
    override def render(value: Str): String = value.plainText
  }
  def select(isInteractiveTerminal: Boolean, environment: Map[String, String]): OutputFormatter = {
    val colourDisabled =
      environment.get("NO_COLOR").exists(_.nonEmpty) || environment.get("TERM").contains("dumb")

    if (isInteractiveTerminal && !colourDisabled) coloured else plain
  }
}
