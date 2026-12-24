import type { DcDiagnostic } from '../dc/client.js'

/** What dc's dry run made of a function of a proposed text. */
export interface TriedFunction {
  readonly functionName: string
  /** The entries the page gave, or `null` when the function was not tried. */
  readonly items: number | null
  /** The value for the next page as JSON, or `null` for none. */
  readonly next: string | null
  /** Why the page failed, or why dc does not try the function; `null` when it was read. */
  readonly problem: string | null
}

/** A diagnostic that has come back in this many checks in a row is one the model does not know how to fix. */
const REPEATS_TO_WARN = 3
const REPEATS_TO_STOP = 4

/**
 * What the tools of one turn found out: how each version of a text did in a dry run, which a proposal of exactly
 * that text shows, and which diagnostics keep coming back, which ends a repair loop that does not move.
 */
export class TurnRecord {
  readonly #tried = new Map<string, Map<string, TriedFunction>>()
  #repeats = new Map<string, number>()

  noteTried(specification: string, tried: TriedFunction): void {
    const key = specification.trim()
    const functions = this.#tried.get(key) ?? new Map<string, TriedFunction>()
    functions.set(tried.functionName, tried)
    this.#tried.set(key, functions)
  }

  triedOf(specification: string): readonly TriedFunction[] {
    return [...(this.#tried.get(specification.trim())?.values() ?? [])]
  }

  /**
   * Notes the errors of a check. A diagnostic counts as the same one by its code and message, wherever it is in the
   * text, and starts over once a check does not have it.
   *
   * @returns what to tell the model when a diagnostic keeps coming back, or `undefined`
   */
  noteCheck(diagnostics: readonly DcDiagnostic[]): string | undefined {
    const before = this.#repeats
    this.#repeats = new Map()
    for (const diagnostic of diagnostics) {
      if (diagnostic.severity !== 'ERROR') continue
      const same = `${diagnostic.code}: ${diagnostic.message}`
      this.#repeats.set(same, (before.get(same) ?? 0) + 1)
    }
    const worst = [...this.#repeats].sort((a, b) => b[1] - a[1])[0]
    if (!worst || worst[1] < REPEATS_TO_WARN) return undefined
    const [same, times] = worst
    return this.stuck
      ? `The error "${same}" came back in ${times} checks in a row. No tool runs any more in this turn: tell the operator which error remains and what you tried.`
      : `The error "${same}" came back in ${times} checks in a row. Do not guess again: read its meaning with lookup_diagnostic and the grammar with get_language_feature before the next check.`
  }

  /** Whether the turn is to end with an answer, since its repairs do not move. */
  get stuck(): boolean {
    return [...this.#repeats.values()].some((times) => times >= REPEATS_TO_STOP)
  }
}
