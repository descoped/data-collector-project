import { ArrowRight, Check, CornerDownRight } from 'lucide-react'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { cn } from '@/lib/cn'
import type { GuideState } from '@/lib/session-store'
import type { ParsedSpecification } from '@/lib/spec-parser'
import { GUIDES, WAYS, type Form, type GuideField, type GuideStep } from './ways'

function shown(field: GuideField, form: Form): boolean {
  return !field.when || form[field.when.field] === field.when.is
}

function filled(step: GuideStep, form: Form): boolean {
  return step.fields
    .filter((field) => shown(field, form) && field.kind !== 'switch' && !field.optional)
    .every((field) => String(form[field.name] ?? '').trim() !== '')
}

function Field({
  field,
  form,
  onChange,
}: {
  field: GuideField
  form: Form
  onChange: (name: string, value: string | number | boolean) => void
}) {
  const id = `guide-${field.name}`
  const value = form[field.name]

  if (field.kind === 'switch') {
    return (
      <div className="flex items-start gap-2.5">
        <Switch id={id} checked={value === true} onCheckedChange={(checked) => onChange(field.name, checked)} />
        <div>
          <Label htmlFor={id} className="text-sm font-normal text-ink">
            {field.label}
          </Label>
          {field.help ? <p className="text-xs text-ink-faint">{field.help}</p> : null}
        </div>
      </div>
    )
  }

  if (field.kind === 'choice') {
    return (
      <fieldset>
        <legend className="mb-1 text-sm text-ink">{field.label}</legend>
        <div className="flex flex-col gap-1">
          {(field.choices ?? []).map((choice) => (
            <label key={choice.value} className="flex items-center gap-2 text-sm text-ink-muted">
              <input
                type="radio"
                name={id}
                value={choice.value}
                checked={value === choice.value}
                onChange={() => onChange(field.name, choice.value)}
                className="accent-[var(--accent-strong)]"
              />
              {choice.label}
            </label>
          ))}
        </div>
      </fieldset>
    )
  }

  return (
    <div>
      <Label htmlFor={id} className="mb-1 block text-sm font-normal text-ink">
        {field.label}
      </Label>
      <Input
        id={id}
        type={field.kind === 'number' ? 'number' : 'text'}
        value={value === undefined ? '' : String(value)}
        placeholder={field.placeholder}
        spellCheck={false}
        autoComplete="off"
        onChange={(event) =>
          onChange(field.name, field.kind === 'number' ? Number(event.target.value) : event.target.value)
        }
        className={cn('h-8', field.kind === 'query' || field.kind === 'number' ? 'font-mono text-[0.8125rem]' : '')}
      />
      {field.help ? <p className="mt-1 text-xs text-ink-faint">{field.help}</p> : null}
      {field.pick ? (
        <p className="mt-1 flex items-center gap-1 text-xs text-accent-foreground">
          <CornerDownRight className="h-3 w-3" aria-hidden="true" />
          or choose it in the sample
        </p>
      ) : null}
    </div>
  )
}

/**
 * The steps of a guided start. Each step asks one thing of the source; what the author fills in is written into the
 * text at once, and the step says what to look at to see that it holds.
 */
export function GuideSteps({
  guide,
  stepId,
  onStep,
  onChange,
  onReattach,
}: {
  guide: GuideState
  stepId: string
  onStep: (step: GuideStep) => void
  onChange: (name: string, value: string | number | boolean) => void
  onReattach: () => void
}) {
  const steps = GUIDES[guide.way] ?? []
  const way = WAYS.find((candidate) => candidate.id === guide.way)

  return (
    <div className="flex flex-col">
      <div className="px-4 pb-3 pt-4">
        <div className="eyebrow">Steps</div>
        <div className="mt-0.5 font-medium text-ink">{way?.title}</div>
      </div>

      {guide.detached ? (
        <div className="mx-4 mb-3 rounded-md border border-warn/40 bg-warn-wash px-3 py-2 text-sm">
          <p className="text-ink">You changed the text by hand, so the text is the specification now and the steps no longer write it.</p>
          <button type="button" onClick={onReattach} className="mt-1 text-accent-foreground underline underline-offset-2">
            Write it from the steps again
          </button>
        </div>
      ) : null}

      <ol className="flex flex-col">
        {steps.map((step, index) => {
          const active = step.id === stepId
          const done = filled(step, guide.form)
          return (
            <li key={step.id} className={cn('border-t border-line', active ? 'bg-surface' : '')}>
              <button
                type="button"
                onClick={() => onStep(step)}
                aria-expanded={active}
                className="flex w-full items-center gap-3 px-4 py-2.5 text-left hover:bg-sunken"
              >
                <span
                  className={cn(
                    'num flex h-5 w-5 shrink-0 items-center justify-center rounded-full border font-mono text-[0.6875rem]',
                    done
                      ? 'border-ok bg-ok-wash text-ok'
                      : active
                        ? 'border-teal text-accent-foreground'
                        : 'border-line-strong text-ink-faint',
                  )}
                >
                  {done ? <Check className="h-3 w-3" aria-hidden="true" /> : index + 1}
                </span>
                <span className={cn('text-sm', active ? 'font-medium text-ink' : 'text-ink-muted')}>{step.title}</span>
              </button>
              {active ? (
                <fieldset disabled={guide.detached} className="flex flex-col gap-3.5 px-4 pb-4 pl-12 disabled:opacity-60">
                  <p className="text-sm text-ink-muted">{step.ask}</p>
                  {step.fields
                    .filter((field) => shown(field, guide.form))
                    .map((field) => (
                      <Field key={field.name} field={field} form={guide.form} onChange={onChange} />
                    ))}
                  {steps[index + 1] ? (
                    <button
                      type="button"
                      onClick={() => onStep(steps[index + 1] as GuideStep)}
                      className="inline-flex items-center gap-1.5 self-start rounded-md border border-line-strong bg-surface px-2.5 py-1 text-sm text-ink hover:border-teal"
                    >
                      Next: {steps[index + 1]?.title}
                      <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                    </button>
                  ) : (
                    <p className="text-sm text-ink-muted">
                      That is every step. Try a page, save the text, then run it with a limit first.
                    </p>
                  )}
                </fieldset>
              ) : null}
            </li>
          )
        })}
      </ol>
    </div>
  )
}

const KIND_WORDS: Record<string, string> = {
  feed: 'pages',
  get: 'request',
  post: 'request',
  put: 'request',
  delete: 'request',
  crawl: 'crawl',
  journey: 'journey',
  connector: 'connector',
}

/** What a text holds, for a text with no guided steps: its functions and what it asks of whoever runs it. */
export function Outline({ parsed, onJump }: { parsed: ParsedSpecification; onJump: (line: number) => void }) {
  return (
    <div className="flex flex-col gap-5 px-4 py-4">
      <div>
        <div className="eyebrow">Outline</div>
        <div className="mt-0.5 font-medium text-ink">{parsed.specificationId ?? 'No specification yet'}</div>
        {parsed.title ? <p className="text-sm text-ink-muted">{parsed.title}</p> : null}
      </div>

      <dl className="grid grid-cols-[4.5rem_minmax(0,1fr)] gap-x-2 gap-y-1 text-sm">
        <dt className="text-ink-faint">topic</dt>
        <dd className="truncate font-mono text-[0.8125rem] text-ink">{parsed.topic ?? '—'}</dd>
        <dt className="text-ink-faint">uses</dt>
        <dd className="font-mono text-[0.8125rem] text-ink">
          {parsed.uses.length > 0 ? parsed.uses.map((use) => `${use.feature} ${use.version}`).join(', ') : '—'}
        </dd>
      </dl>

      <div>
        <div className="eyebrow mb-1">Functions</div>
        {parsed.functions.length === 0 ? (
          <p className="text-sm text-ink-muted">None yet.</p>
        ) : (
          <ul className="flex flex-col">
            {parsed.functions.map((fn) => (
              <li key={`${fn.id}-${fn.line}`}>
                <button
                  type="button"
                  onClick={() => onJump(fn.line)}
                  className="flex w-full items-baseline gap-2 rounded-sm px-1 py-1 text-left hover:bg-surface"
                >
                  <span className="w-14 shrink-0 font-mono text-xs text-accent-foreground">{fn.kind}</span>
                  <span className="min-w-0 truncate font-mono text-[0.8125rem] text-ink">
                    {fn.id}
                    {fn.params.length > 0 ? <span className="text-ink-faint">({fn.params.join(', ')})</span> : null}
                  </span>
                  <span className="ml-auto shrink-0 text-xs text-ink-faint">{KIND_WORDS[fn.kind] ?? ''}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>

      {parsed.parameters.length > 0 ? (
        <div>
          <div className="eyebrow mb-1">Parameters</div>
          <ul className="flex flex-col">
            {parsed.parameters.map((parameter) => (
              <li key={parameter.name}>
                <button
                  type="button"
                  onClick={() => onJump(parameter.line)}
                  className="flex w-full items-baseline gap-2 rounded-sm px-1 py-1 text-left hover:bg-surface"
                >
                  <span className="font-mono text-[0.8125rem] text-ink">{parameter.name}</span>
                  <span className="min-w-0 truncate font-mono text-xs text-ink-faint">{parameter.defaultValue}</span>
                </button>
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </div>
  )
}
