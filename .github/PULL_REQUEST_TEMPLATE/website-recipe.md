## Website recipe

- Site/domain:
- Related diagnostic issue(s):
- Reports represented:
- Detected system: HTML / JSON API / MacCMS / browser-only
- What failed before:
- What this recipe changes:

## Verification

- [ ] Home rows and categories
- [ ] Filters
- [ ] Search, including partial-title search
- [ ] Pagination reaches its real end and de-duplicates results
- [ ] Details and complete episode lists
- [ ] Play discovery uses only public, non-DRM media
- [ ] Redacted fixture added or updated
- [ ] `python3 tools/validate-website-recipes.py` passes

## Safety and privacy

- [ ] No cookies, authorization values, tokens, signatures or personal data
- [ ] No playable media URLs in the recipe or fixture
- [ ] No executable JavaScript/Kotlin or remotely supplied code
- [ ] No CAPTCHA/Turnstile automation
- [ ] No login, paywall, premium/VIP or DRM bypass
- [ ] Any browser-only behavior and public headers are explained above

## Reviewer decision

- [ ] I inspected the endpoints, mappings and fixture
- [ ] I approve publishing this recipe
