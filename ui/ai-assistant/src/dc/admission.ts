import { AsyncLocalStorage } from 'node:async_hooks'
import {
  LlmClientError,
  type AttemptOutcome,
  type CallInfo,
  type Limiter,
  type Permit,
} from '@descoped/llm-client'
import type { DcAdmission, DcClient } from './client.js'

/** How long a call to a vendor waits for dc to admit it: a person waits for the answer. */
const WITHIN = 'PT30S'

const NOT_SENT: AttemptOutcome = { error: { kind: 'cancelled' }, safe_headers: {} }

/** The permit of a call to a host that the operator did not declare in dc: there is nothing to give back. */
const UNLIMITED: Permit = { release: () => {} }

/** The operator whose request is being answered: dc is asked with their token, which is never kept. */
const operator = new AsyncLocalStorage<string | null>()

/** Runs `work` for one request of an operator, so that dc admits its calls to a vendor with the operator's token. */
export function asOperator<T>(bearerToken: string | null, work: () => Promise<T>): Promise<T> {
  return operator.run(bearerToken, work)
}

/**
 * Admits each call to a model vendor through dc's host limiter, which the tasks of dc share: `POST /admissions`
 * before the call is sent, and its status, its rate limit headers and its token usage told when it ends. The
 * operator declares the host of a vendor in dc's configuration, with the caps and budgets that hold for it; dc answers
 * 404 with the reason `undeclared` for a host that is not declared, and the call is sent without a permit.
 *
 * It fails closed: a call that dc refuses, or cannot be asked about, is not sent, and any other 404 is no answer of dc's limiter.
 *
 * @param urls the URL of each provider profile's vendor, by the profile's id
 */
export function createDcLimiter(dc: DcClient, urls: ReadonlyMap<string, string>): Limiter {
  async function admit(info: CallInfo, bearerToken: string | null): Promise<Permit> {
    const url = urls.get(info.provider)
    if (url === undefined) {
      throw LlmClientError.internal(`The profile '${info.provider}' has no URL to admit`)
    }
    let admission: DcAdmission
    try {
      admission = await dc.admit(bearerToken, { url, method: 'POST', within: WITHIN })
    } catch {
      throw refused("dc's host limiter could not be asked")
    }
    switch (admission.kind) {
      case 'undeclared':
        return UNLIMITED
      case 'refused':
        throw refused(admission.message)
      case 'admitted':
        return permit(dc, bearerToken, admission)
    }
  }

  return {
    acquire(info, signal) {
      if (signal?.aborted) {
        return Promise.reject(LlmClientError.cancelled())
      }
      const admitted = admit(info, operator.getStore() ?? null)
      if (!signal) {
        return admitted
      }
      return new Promise((resolve, reject) => {
        // The request to dc is not aborted: dc could admit it with nobody left to give the permit back.
        const cancel = (): void => {
          reject(LlmClientError.cancelled())
          admitted.then((late) => late.release(NOT_SENT)).catch(() => {})
        }
        signal.addEventListener('abort', cancel, { once: true })
        admitted.then(resolve, reject).finally(() => signal.removeEventListener('abort', cancel))
      })
    },
  }
}

function refused(message: string): LlmClientError {
  return LlmClientError.rateLimited('limiter', undefined, message)
}

function permit(
  dc: DcClient,
  bearerToken: string | null,
  admission: Extract<DcAdmission, { kind: 'admitted' }>,
): Permit {
  return {
    release(outcome) {
      const told =
        outcome.http_status === undefined && outcome.error?.kind === 'cancelled'
          ? dc.giveUpAdmission(bearerToken, admission.id)
          : dc.answerAdmission(bearerToken, admission.id, answerOf(outcome, admission.readsBody))
      // dc gives a permit back by itself when it is not told, so a failure here costs a place for a while.
      told.catch(() => console.warn(JSON.stringify({ event: 'dc_admission_not_released' })))
    },
  }
}

/** What dc is told of a call that ended: never its text, only what the limiter reads. */
function answerOf(outcome: AttemptOutcome, readsBody: boolean): Record<string, unknown> {
  if (outcome.http_status === undefined) {
    return {}
  }
  return {
    status: statusOf(outcome.http_status, outcome),
    headers: outcome.safe_headers,
    ...(readsBody && outcome.usage ? { body: { usage: outcome.usage } } : {}),
  }
}

/** A vendor can answer 200 and refuse within the stream: dc is told the status that the refusal stands for. */
function statusOf(status: number, outcome: AttemptOutcome): number {
  if (status >= 200 && status < 300) {
    if (outcome.error?.kind === 'rate_limited') return 429
    if (outcome.error?.kind === 'transient') return 503
  }
  return status
}
