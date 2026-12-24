import { probeSpecification } from '@/api/endpoints'
import { DcApiError } from '@/api/types'
import { sessionStore } from '@/lib/session-store'
import { readOutline } from '@/lib/outline'

export type FetchedSample = { id: string; label: string } | { problem: string }

/**
 * Fetches one answer of a function of the text in the editor, for real, and keeps it as the newest sample of the
 * session. It is sent only from a click of the operator: the button of the Sample tab, or the confirmation of a fetch
 * the assistant proposed.
 *
 * The parameters are those the Run tab holds. The arguments are the ones given, or else the ones of the draft, in
 * both cases only those the function takes: its own parameters, a feed's paging value, and the URL of a crawl's page.
 */
export async function fetchSample(
  functionId: string,
  given?: Record<string, string | number | boolean | null>,
): Promise<FetchedSample> {
  const draft = sessionStore.getEditorDraft()
  try {
    const fn = (await readOutline(draft.text)).functions.find((candidate) => candidate.id === functionId)
    const takes = new Set([...(fn?.params ?? []), ...(fn?.startPagingVar ? [fn.startPagingVar] : []), ...(fn?.kind === 'crawl' ? ['url'] : [])])
    const args: Record<string, string | number | boolean | null> = {}
    for (const [name, value] of Object.entries(given ?? draft.defaultArguments)) {
      if (takes.has(name)) args[name] = value
    }
    const parameters: Record<string, string> = {}
    for (const [name, value] of Object.entries(draft.settings.parameters ?? {})) {
      if (value !== '') parameters[name] = value
    }
    const result = await probeSpecification(functionId, {
      specification: draft.text,
      ...(Object.keys(parameters).length > 0 ? { parameters } : {}),
      ...(Object.keys(args).length > 0 ? { arguments: args } : {}),
    })
    if (result.failure || !result.response) {
      return { problem: result.failure ?? 'The source returned no response.' }
    }
    const answer = result.response
    const id = `fetched-${Date.now()}`
    const label = `${answer.status} from ${result.request?.url ?? functionId}${answer.truncated ? ' (truncated)' : ''}`
    sessionStore.addSample({
      id,
      label,
      path: result.request?.url ?? '',
      status: answer.status,
      contentType: answer.contentType ?? 'application/octet-stream',
      body: answer.body ?? '',
      ...(answer.body === null && answer.bodyBase64 ? { bodyBase64: answer.bodyBase64 } : {}),
    })
    return { id, label }
  } catch (error) {
    if (error instanceof DcApiError && error.kind === 'diagnostics') {
      return { problem: 'The specification has errors. Fix the errors in Problems, then fetch.' }
    }
    if (error instanceof DcApiError && error.kind === 'forbidden') {
      // the server's own words name the key an operator sets to allow it
      return { problem: `${error.serverMessage ?? 'This server does not return source content'}. Or paste a response.` }
    }
    return {
      problem: error instanceof DcApiError ? (error.serverMessage ?? error.message) : 'The sample could not be fetched.',
    }
  }
}
