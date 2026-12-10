#!/usr/bin/env node
// Reminds an agent to update the docs after it edits code. Shared by the Claude Code PostToolUse hook
// (.claude/settings.json, runs this file) and the OpenCode plugin (.opencode/plugins/, imports it).
// ponytail: only sees edit tools; code changed through a shell command does not trigger it.
import { readFileSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'

const EVERY_MS = 30 * 60_000 // at most one reminder per session in this window
const CODE = /(^|\/)(src|mod|test|tools|bench|addons)\//

export const MESSAGE = `Docs reminder (pz-butter): you changed code. Before you finish, update the docs it affects:
- docs/TODO.md (hub) says which docs/todo/*.txt file each task goes in: tick what is done, add new open points (builds, runs, checks, variant rounds).
- the plan or progress ledger the task came from (tick its boxes too).
- SETTINGS.md for new or changed keys; README.md for covered mods or user-visible behaviour.`

export function reminder(input, session, now = Date.now()) {
  const i = input ?? {}
  const paths = [i.file_path, i.filePath, i.path, i.relative_path].filter((p) => typeof p === 'string')
  const patch = i.patchText ?? i.patch
  if (typeof patch === 'string') for (const m of patch.matchAll(/^\*\*\* (?:Add|Update|Delete) File: (.+)$/gm)) paths.push(m[1])
  if (!paths.some((p) => CODE.test(p) && !p.startsWith('/tmp/') && !/(^|\/)docs\//.test(p))) return null
  const stamp = join(tmpdir(), `pzb-docs-reminder-${String(session).replace(/\W/g, '_')}`)
  try { if (now - statSync(stamp).mtimeMs < EVERY_MS) return null } catch {}
  try { writeFileSync(stamp, '') } catch {}
  return MESSAGE
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const e = JSON.parse(readFileSync(0, 'utf8'))
    const text = reminder(e.tool_input, e.session_id)
    if (text) console.log(JSON.stringify({ hookSpecificOutput: { hookEventName: 'PostToolUse', additionalContext: text } }))
  } catch {} // a reminder must never break a tool call
}
