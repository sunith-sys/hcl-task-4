# HCL Task 4 – Handling cookies and CAPTCHA when opening a URL

Java + Selenium 4 Maven project.

| Part | Sites used |
|---|---|
| a) URL is valid but gives many cookies | bmw.com, mercedes-benz.com, formula1.com, mercedesamgf1.com |
| b) URL is valid but expects a CAPTCHA | newerp.kluniversity.in (KL University ERP login) |

## Run
1. Import as a Maven project in Eclipse / IntelliJ (Selenium downloads automatically).
2. Run `hcl.task4.Task4Runner` as a Java application.
3. Optional program argument:
   - *(none)* – run everything
   - `cookies` – only part (a)
   - `captcha` – only part (b)
   - any URL, e.g. `https://www.bmw.de` – run both checks on that URL

Needs Java 17+ and Google Chrome. Selenium Manager fetches chromedriver itself.
A summary table is printed at the end.

## Files
- `UrlAccessHandler.java` – reusable helper methods (status check, cookie banner, CAPTCHA)
- `Task4Runner.java` – runs the scenarios on the sites above and prints the summary
- `Screenshots.java` – saves numbered screenshots of every step

## Screenshots
On by default. Turn off with `TAKE_SCREENSHOTS = false` at the top of `Task4Runner.java`.
Each run saves PNGs to its own folder inside the project, e.g.
`screenshots/run_2026-12-02_14-50-03/02_bmw.com_cookie-banner-found.png`

| Part | Screenshots taken |
|---|---|
| a) Cookies | `page-opened` → `cookie-banner-found` (just before clicking Accept) → `cookies-accepted`; or `no-accept-button-found` → `banner-removed-with-js`; plus `cookie-error-400` → `after-clearing-cookies` when the server rejects old cookies |
| b) CAPTCHA | `page-opened` → `login-page` → `captcha-shown` → `captcha-solved` or `captcha-not-solved` (or `no-captcha-found`) |
| Any error | `error` |

The `captcha-solved` screenshot of the KL ERP shows your dashboard after you log in, so
treat that file as personal.

## What it does
**Step 0 – is the link valid?** Checks the HTTP status code with plain Java first
(Selenium cannot read status codes). 404 / unreachable = broken link → FAIL.
403 / 429 / 503 = usually bot protection, so it still tries a real browser.

**a) Cookies**
- Finds the "Accept all" button in the normal page, **inside shadow DOM** (common on big
  brand sites – normal locators cannot see it), or **inside an iframe**, and clicks it.
- Prints where the button was found and how many cookies the site set before/after.
- No usable button → removes the banner with JavaScript (last resort).
- Server answers 400 "Request Header Or Cookie Too Large" → deletes cookies and reloads.
- Cookie banners are often shown only to European visitors. If a site shows none, try its
  EU version: `https://www.bmw.de` or `https://www.mercedes-benz.de`.

**b) CAPTCHA**
- Opens the ERP, clicks "Login" if the CAPTCHA is not on the first page, and detects the
  CAPTCHA (image/text CAPTCHA, Google reCAPTCHA, hCaptcha, Cloudflare).
- The script does **not** solve it. It waits 2 minutes for a person to type their own
  username, password and the CAPTCHA text and press Login. The script never types or
  stores the password.
- Solved → PASS. Not solved → SKIPPED (blocked by CAPTCHA), not FAILED.
- If "Login" on the ERP home page only opens a menu, put the login page's own URL in
  `CAPTCHA_SITE` (or pass it as the program argument).

## How it was tested
Compiled against Selenium 4.27 and run in headless Chrome on local copies of each
situation (shadow-DOM banner, iframe banner, banner without a button, HTTP 400 cookie
error, image-CAPTCHA login behind a "Login" link, reCAPTCHA widget, invisible reCAPTCHA
badge). It has not been run against the live BMW / Mercedes / F1 / KL ERP sites.
# hcl-task-4
