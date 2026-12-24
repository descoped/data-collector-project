import * as React from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { ArrowRight, FileText, Upload } from 'lucide-react'
import { storedSpecificationsQueryOptions } from '@/api/queries'
import { Chip, Page, Section } from '@/components/shared'
import { ACME_GALLERY, type AcmeGalleryEntry } from '@/generated/acme-gallery'
import { sessionStore } from '@/lib/session-store'
import { useOutline } from '@/lib/outline'
import { startForm, WAYS, writeText, type Way } from './ways'

function useDraft() {
  return React.useSyncExternalStore(
    (listener) => sessionStore.subscribe(listener),
    () => sessionStore.getEditorDraft(),
  )
}

function WayRow({ way, onChoose }: { way: Way; onChoose: (way: Way) => void }) {
  return (
    <li>
      <button
        type="button"
        onClick={() => onChoose(way)}
        className="group grid w-full grid-cols-1 gap-x-8 gap-y-2 border-t border-line px-1 py-4 text-left hover:bg-sunken sm:grid-cols-[minmax(0,1fr)_19rem]"
      >
        <span className="min-w-0">
          <span className="flex items-center gap-2 text-base font-medium text-ink">
            {way.title}
            <ArrowRight
              className="h-4 w-4 -translate-x-1 text-teal opacity-0 transition group-hover:translate-x-0 group-hover:opacity-100 group-focus-visible:translate-x-0 group-focus-visible:opacity-100"
              aria-hidden="true"
            />
          </span>
          <span className="mt-0.5 block max-w-[60ch] text-ink-muted">{way.when}</span>
        </span>
        <span className="self-center font-mono text-xs leading-5 text-ink-faint">
          <span className="block text-accent-foreground">{way.sketch[0]}</span>
          <span className="block">{way.sketch[1]}</span>
        </span>
      </button>
    </li>
  )
}

export function AuthorHome() {
  const navigate = useNavigate()
  const draft = useDraft()
  const stored = useQuery({ ...storedSpecificationsQueryOptions(), retry: false })
  const fileRef = React.useRef<HTMLInputElement | null>(null)
  const outline = useOutline(draft.text)
  const open = draft.text.trim() ? outline : null

  const choose = (way: Way) => {
    if (way.id === 'document') {
      void navigate({ to: '/author/draft' })
      return
    }
    if (way.guided) {
      const form = startForm(way.id)
      sessionStore.loadIntoEditor({
        text: writeText(way.id, form),
        label: way.title,
        guide: { way: way.id, form, detached: false },
      })
    } else {
      const example = ACME_GALLERY.find((entry) => entry.mode === 'journey')
      sessionStore.loadIntoEditor({
        text: example?.text ?? '',
        label: way.title,
        defaultFunction: example?.defaultFunction ?? null,
        defaultArguments: example?.defaultArguments ?? {},
        savedAnswers: example?.savedAnswers ?? [],
        resumeNotice: example
          ? 'A journey has no guided steps yet. This is Acme’s export journey: adapt it to your source, or ask the assistant.'
          : null,
      })
    }
    void navigate({ to: '/author' })
  }

  const openExample = (entry: AcmeGalleryEntry) => {
    sessionStore.loadIntoEditor({
      text: entry.text,
      label: entry.title,
      defaultFunction: entry.defaultFunction,
      defaultArguments: entry.defaultArguments,
      savedAnswers: entry.savedAnswers,
    })
    void navigate({ to: '/author' })
  }

  const openFile = async (file: File | undefined) => {
    if (!file) return
    const text = await file.text()
    sessionStore.loadIntoEditor({ text, label: file.name.replace(/\.dc$/, '') })
    void navigate({ to: '/author' })
  }

  return (
    <Page
      area="Author"
      title="How does the source provide its data?"
      lede="A specification declares how dc reads one source and what becomes a position on its stream. Choose the way that fits the source. dc builds the specification with you one step at a time, and you test each step against a real response."
    >
      {open ? (
        <Link
          to="/author"
          className="mb-6 flex items-center justify-between gap-4 rounded-md border border-teal/40 bg-teal-wash px-4 py-3 text-accent-foreground hover:border-teal"
        >
          <span className="min-w-0">
            <span className="eyebrow block text-accent-foreground">Open in the workbench</span>
            <span className="block truncate font-medium">
              {open.specificationId ?? draft.label}
              {open.title ? <span className="font-normal"> · {open.title}</span> : null}
            </span>
          </span>
          <span className="flex shrink-0 items-center gap-2">
            {sessionStore.isDirty() ? <Chip tone="warn">not saved</Chip> : <Chip tone="ok">saved</Chip>}
            <ArrowRight className="h-4 w-4" aria-hidden="true" />
          </span>
        </Link>
      ) : null}

      <ul className="border-b border-line">
        {WAYS.map((way) => (
          <WayRow key={way.id} way={way} onChoose={choose} />
        ))}
      </ul>

      <div className="mt-10 grid grid-cols-1 gap-10 lg:grid-cols-2">
        <Section title="Worked examples" aside="Acme, the stand-in source of dc’s guides">
          <ul className="flex flex-col">
            {ACME_GALLERY.map((entry) => (
              <li key={entry.id}>
                <button
                  type="button"
                  onClick={() => openExample(entry)}
                  className="flex w-full items-baseline gap-3 rounded-sm px-1 py-1.5 text-left hover:bg-sunken"
                >
                  <span className="w-20 shrink-0 truncate font-mono text-xs text-ink-faint" title={entry.mode}>{entry.mode.split(' ')[0]}</span>
                  <span className="min-w-0 truncate text-ink">{entry.title}</span>
                </button>
              </li>
            ))}
          </ul>
        </Section>

        <Section
          title="Stored on this server"
          aside={
            <Link to="/specifications" className="text-accent-foreground underline-offset-2 hover:underline">
              All specifications
            </Link>
          }
        >
          {stored.isError ? (
            <p className="text-ink-muted">This server stores no specifications. Its operator sets where they are stored.</p>
          ) : (stored.data ?? []).length === 0 ? (
            <p className="text-ink-muted">No stored specifications yet. Specifications you save in the workbench appear here.</p>
          ) : (
            <ul className="flex flex-col">
              {[...(stored.data ?? [])]
                .sort((a, b) => b.modified.localeCompare(a.modified))
                .slice(0, 6)
                .map((spec) => (
                  <li key={spec.name}>
                    <Link
                      to="/specifications/$name"
                      params={{ name: spec.name }}
                      className="flex items-baseline gap-3 rounded-sm px-1 py-1.5 hover:bg-sunken"
                    >
                      <FileText className="h-3.5 w-3.5 shrink-0 self-center text-ink-faint" aria-hidden="true" />
                      <span className="min-w-0 truncate font-mono text-[0.8125rem] text-ink">{spec.name}</span>
                      <span className="num ml-auto shrink-0 text-xs text-ink-faint">
                        {new Date(spec.modified).toLocaleDateString()}
                      </span>
                    </Link>
                  </li>
                ))}
            </ul>
          )}
          <div className="mt-3 flex flex-wrap gap-x-5 gap-y-1 text-sm">
            <button
              type="button"
              className="text-accent-foreground underline-offset-2 hover:underline"
              onClick={() => {
                sessionStore.loadIntoEditor({ text: '', label: 'Untitled specification' })
                void navigate({ to: '/author' })
              }}
            >
              Start with an empty specification
            </button>
            <button
              type="button"
              className="inline-flex items-center gap-1.5 text-accent-foreground underline-offset-2 hover:underline"
              onClick={() => fileRef.current?.click()}
            >
              <Upload className="h-3.5 w-3.5" aria-hidden="true" />
              Open a .dc file
            </button>
            <input
              ref={fileRef}
              type="file"
              accept=".dc,text/plain"
              className="sr-only"
              aria-label="Open a .dc file"
              onChange={(event) => void openFile(event.target.files?.[0])}
            />
          </div>
        </Section>
      </div>
    </Page>
  )
}
