# Workspaces

A workspace is a dashboard for an API you use. It lives in one `.osadapter` file (JSON) that describes the API's address, how to sign in, the tabs and widgets to show, and the actions you can run. Your access token is never in the file: you paste it once on the phone, where it stays.

## Start a workspace

In the **Workspaces** tab, tap **+**:

| Option | What you get |
|---|---|
| Build with AI | Opens ChatGPT or Gemini, or copies a prompt for any AI chat or coding agent. The AI interviews you, then writes the workspace; you paste it back with **Paste a workspace**. |
| Start blank | A name, an API address and a sign-in method. You add tabs and widgets yourself. |
| GitHub | Your open pull requests, reviews waiting for you and assigned issues. Needs a personal access token. |
| GitLab | Merge requests, reviews, issues, projects and your activity. Works with gitlab.com or a self-hosted GitLab. |
| Demo | Sample hours, tasks and activity made on the phone. Works offline and sends nothing. |
| Paste a workspace | Reads workspace JSON from the clipboard, such as an AI's reply. A pasted workspace never replaces one you already have. |
| Import a file | An `.osadapter` someone shared with you, such as a template for your company's tools. |

Tap **Edit** to add or remove widgets and tabs. Hold a row and drag it to change the order.

## File format

```json
{
  "format": "openshortcuts-adapter",
  "version": 2,
  "id": "tracker",
  "name": "Tracker",
  "subtitle": "Hours and tasks",
  "baseUrl": "https://api.example.com/v1",
  "authKind": "bearer",
  "tabs": [
    { "id": "overview", "label": "Overview", "widgets": [ ... ] }
  ],
  "globalActions": [ ... ]
}
```

- `authKind`: `bearer` (sends `Authorization: Bearer <token>`), `private_token` (sends `PRIVATE-TOKEN: <token>`), `custom` (the token in the header named by `authHeader`, after `authPrefix`) or `none`. `authHeader` and `authPrefix` change the header for any kind.
- `tokenOptional: true` lets the workspace work without a token (a token then adds more, like private repos).
- `inputs`: things to ask for besides a token, like `[{ "key": "username", "label": "GitHub username" }]`. Endpoints use them as `{{input.username}}`. They're kept on the phone with the token.
- `openApiUrl`: where the API's OpenAPI (JSON) description is, so endpoints can be picked from a list when adding a widget.
- `allowedDomains`: other hosts the workspace may call. The token is only sent to `baseUrl`'s host and these.
- Paths such as `data.items[*].name` pick values out of JSON responses. `[*]` walks every item of a list.
- `{{field}}` in an endpoint or body is filled from the row you tapped or from an action's fields. `{{today}}`, `{{month}}`, `{{since_7d}}`, `{{since_120d}}`, `{{year}}`, `{{year_start}}` (1 January) and `{{last_year_end}}` (31 December of last year, for APIs whose `after` skips the day you give) are built in. A whole URL at the start of an endpoint (`{{pull_request.url}}/reviews`) is used as is.
- Any path can also be a template: `{{first_name}} {{last_name}}`, with pipes `|upper`, `|lower`, `|trim`, `|date`, `|number`, `|first:20`, `|default:none` and `|map:dirty=Has conflicts;clean=Ready`.

## Widgets

Every widget has `id`, `type`, `title`, `tint` and usually an `endpoint`. `pages` (up to 50) reads more pages of a list, 100 items each on most APIs; reading stops at the last page, and the widget counts up while it waits.

| Type | What it shows | Main fields |
|---|---|---|
| `stat_grid` | Two-column numbers, optionally against a target | `metrics[]`: `label`, `valuePath`, `targetPath`, `suffix` |
| `target_bar` | One large number with a bar toward its goal, plus slim rows for related totals | `metrics[]` with `targetPath` |
| `progress_ring` | A ring toward a goal | `currentPath`, `targetPath`, `unit` |
| `bar_chart` | Bars per day or week; counts items or sums a field | `itemsPath`, `metaPath` (date), `valuePath`, `bucket` (`day`/`week`), `range` (`rolling`/`thisWeek`), `count`, `target`, `unit` |
| `breakdown` | Totals per group, largest first, with an Other row | `itemsPath`, `groupPath`, `valuePath`, `unit`, `count` |
| `heatmap_chart` | A year of activity, one square per day | `itemsPath`, `metaPath` |
| `live_status` | Whether something is running, with a start or stop button. Running, it counts up from `startedAtPath` (or from when it started, if the API has no start time); `holdToStop: true` makes the stop button press-and-hold; holding the card opens `editActionId` to change what's running | `activePath`, `activeTitlePath`, `subtitlePath`, `startedAtPath`, `holdToStop`, `activeActionId`, `inactiveActionId`, `editActionId` |
| `share_card` | Stracode: a photo card of your recent commits to share, with a route line of your day and the AIs credited in `Co-Authored-By` trailers. Reads a profile at `endpoint`, then commits at `itemsEndpoint` with the profile's fields filled in (`{{login}}`) | `endpoint`, `titlePath` (your handle), `itemsEndpoint`, `itemsPath`, `metaPath` (commit time), `messagePath`, `groupPath` (repo), `valuePath` (commits per item, e.g. a push) |
| `action_grid` | Colored tiles that run actions or your shortcuts | `actionRefs[]` |
| `profile_card` | The signed-in user | `titlePath`, `subtitlePath`, `metaPath`, `badgePath` |
| `note_card` | A short note | `body` |
| `list` / `grouped_list` | Rows you can search, swipe and open | `itemsPath`, `titlePath`, `subtitlePath`, `badgePath`, `metaPath`, `valuePath`, `groupPath` or `groupBy: "week"`, `badgeTints`, `rowActions`, `detail` |

A row's `detail` can show the item's Markdown body, extra fields, comments, commits and file changes from their own endpoints. `merge` adds more reads to the item under a key, e.g. `{ "repo": "{{base.repo.url}}" }` for your permissions on a repository. After an action works, the detail and the list behind it are read again.

## Actions

```json
{
  "id": "start_timer",
  "title": "Start Timer",
  "method": "POST",
  "endpoint": "/timer/start",
  "bodyTemplate": "{\"description\": \"{{description}}\"}",
  "params": [{ "key": "description", "label": "What are you working on?" }]
}
```

A param with `optionsEndpoint` shows a list to pick from (a project, a label). A `default` can be a template filled from what's on screen (`"{{data.title}}"`), with `defaultLabel` for the name of a picked id. `confirmMessage` asks before running. `showIf: ["repo.permissions.push", "mergeable"]` shows the action only when every path reads true, so people only see what they're allowed to do.

## From shortcuts and automations

Add **Get Workspace Data** to read a value from any widget you have: a metric, how many items a list has, whether a timer runs. It's saved under its own name (`{This week}`) and an **If** can test it. The same values can go on the home screen with the **Workspace value** widget.

Add **Run Workspace Action** to a shortcut, pick the action and fill in its fields once. Text fields can use shortcut variables. If a `live_status` widget starts or stops with that action, its state is checked first: starting something already running, or stopping nothing, is skipped. The result shows in the automation's notification.

## Privacy

- The token is stored on the phone, excluded from Android backups, and never written to exported files.
- Cached responses stay in storage that isn't backed up.
- Exported `.osadapter` files contain the layout only, so you can share a template with your team without sharing access.
