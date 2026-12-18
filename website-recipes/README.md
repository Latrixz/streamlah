# Website recipes

Website recipes are reviewed, declarative instructions for a site's public catalogue. They describe requests, field
mappings and pagination; they cannot execute Kotlin or JavaScript. A recipe is proposed from sanitized user reports,
verified against a redacted fixture, reviewed in a pull request and signed through StreamLah's normal release process.

## Workflow

1. A user explicitly exports a website diagnostic from StreamLah and attaches it to a GitHub issue.
2. A maintainer or supervised agent reproduces the public site, classifies it and creates a recipe plus fixture.
3. `tools/validate-website-recipes.py` checks its schema, secrets policy and fixture expectations.
4. The recipe PR explains the evidence, behavior and policy impact using the website-recipe PR template.
5. A maintainer reviews and merges it. No report or generated change is merged automatically.

Recipes belong in `recipes/<id>.json`; optional redacted fixtures belong in `fixtures/<id>.json`. A fixture may contain
small invented or minimized samples sufficient to test mappings. Never commit full pages, cookies, authorization
headers, access tokens, signed media URLs, personal data, CAPTCHA material, paywall responses or DRM data.

## Placeholders

Paths and bodies may use `{query}`, `{page}`, `{offset}`, `{cursor}`, `{id}`, `{season}` and `{episode}`. Mapping values
are dotted JSON paths or CSS selectors prefixed with `css:`. They are data, not executable expressions.

Run the checks locally:

```sh
python3 tools/validate-website-recipes.py
```
