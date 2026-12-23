import type * as React from 'react'

/** A page that reads as a document, with the margins of one. The workbench and the browsers fill the window. */
export function Padded({ children }: { children: React.ReactNode }) {
  return <div className="mx-auto w-full max-w-6xl px-5 py-6 sm:px-8">{children}</div>
}
