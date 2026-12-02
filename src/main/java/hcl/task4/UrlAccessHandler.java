package hcl.task4;

import org.openqa.selenium.By;
import org.openqa.selenium.Cookie;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.JavascriptException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * Helper methods for HCL Task 4 - opening / verifying a URL when the site does not let us in easily.
 *
 * a) URL is valid but the page throws a lot of cookies at us
 *    - Cookie-consent banner covers the page -> click "Accept all". The button may be in the
 *      normal page, inside a SHADOW DOM (common on big brand sites), or inside an IFRAME.
 *    - No usable button -> remove the banner with JavaScript (last resort).
 *    - Too many / stale cookies give 400 "Request Header Or Cookie Too Large" -> delete
 *      cookies and reload.
 *
 * b) URL is valid but the site asks for a CAPTCHA
 *    - A CAPTCHA exists to stop automated scripts, so the script must NOT try to crack it.
 *    - Detect it, then pause so a person can solve it, or report SKIPPED (blocked).
 *
 * Do NOT set an implicit wait with this class: findElements() is used to check
 * "is it there?" and an implicit wait would make every check slow.
 */
public class UrlAccessHandler {

    private final WebDriver driver;
    private final JavascriptExecutor js;

    // Lower-cases element text inside XPath so "LOGIN", "Login" and "login" all match.
    static final String LOWER_TEXT =
            "translate(normalize-space(.),'ABCDEFGHIJKLMNOPQRSTUVWXYZ','abcdefghijklmnopqrstuvwxyz')";

    // Texts of "accept cookies" buttons, most specific first (checked case-insensitively).
    private static final List<String> ACCEPT_TEXT_PATTERNS = List.of(
            "^(accept|allow|agree to) all",            // Accept all, Accept all cookies, Allow all, Agree to all
            "^alle (akzeptieren|zulassen)",            // German sites, e.g. bmw.de / mercedes-benz.de
            "^(i )?(accept|agree|allow)( cookies)?$",  // Accept, I agree, Allow cookies
            "^(got it|understood)$"
    );

    // Finds a visible button whose text matches a pattern - in the page AND inside every
    // open shadow root (normal Selenium locators cannot see into shadow roots).
    // Returns [element, isInsideShadowDom, buttonText] or null.
    private static final String FIND_ACCEPT_BUTTON_JS = String.join("\n",
            "var patterns = arguments[0];",
            "function collect(root, out) {",
            "  root.querySelectorAll('button, [role=\"button\"], a, input[type=\"button\"], input[type=\"submit\"]')",
            "      .forEach(function (e) { out.push(e); });",
            "  root.querySelectorAll('*').forEach(function (e) { if (e.shadowRoot) collect(e.shadowRoot, out); });",
            "  return out;",
            "}",
            "function visible(e) {",
            "  var r = e.getBoundingClientRect(), s = getComputedStyle(e);",
            "  return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';",
            "}",
            "var buttons = collect(document, []).filter(visible);",
            "for (var i = 0; i < patterns.length; i++) {",
            "  var re = new RegExp(patterns[i], 'i');",
            "  for (var j = 0; j < buttons.length; j++) {",
            "    var b = buttons[j];",
            "    var text = (b.innerText || b.value || b.getAttribute('aria-label') || '').replace(/\\s+/g, ' ').trim();",
            "    if (text.length > 0 && text.length < 40 && re.test(text)) {",
            "      return [b, b.getRootNode() instanceof ShadowRoot, text];",
            "    }",
            "  }",
            "}",
            "return null;");

    // Removes fixed/sticky cookie or consent banners, including ones living in shadow roots.
    private static final String REMOVE_BANNER_JS = String.join("\n",
            "var removed = 0;",
            "function sweep(root) {",
            "  root.querySelectorAll('*').forEach(function (e) {",
            "    if (!e.isConnected) return;",
            "    var tag = e.tagName.toLowerCase();",
            "    var cls = typeof e.className === 'string' ? e.className : '';",
            "    var looksLikeBanner = /cookie|consent|onetrust|gdpr/i.test(e.id + ' ' + cls + ' ' + tag);",
            "    var pos = getComputedStyle(e).position;",
            "    var isOverlay = pos === 'fixed' || pos === 'sticky' || tag.indexOf('-') > 0;",
            "    if (looksLikeBanner && isOverlay) { e.remove(); removed++; }",
            "    else if (e.shadowRoot) { sweep(e.shadowRoot); }",
            "  });",
            "}",
            "sweep(document);",
            "document.documentElement.style.overflow = 'auto';",   // banners often lock scrolling
            "document.body.style.overflow = 'auto';",
            "return removed;");

    // reCAPTCHA, hCaptcha, Cloudflare and classic image/text CAPTCHAs (like university ERP logins).
    private static final By CAPTCHA_ELEMENTS = By.cssSelector(String.join(", ",
            "iframe[src*='recaptcha']", "iframe[src*='hcaptcha']", "iframe[src*='challenges.cloudflare.com']",
            ".g-recaptcha", ".h-captcha",
            "img[src*='captcha' i]", "img[id*='captcha' i]", "img[alt*='captcha' i]",
            "input[name*='captcha' i]", "input[id*='captcha' i]", "input[placeholder*='captcha' i]",
            "input[name*='verifycode' i]"));

    private String screenshotSite;   // null = screenshots switched off

    public UrlAccessHandler(WebDriver driver) {
        this.driver = driver;
        this.js = (JavascriptExecutor) driver;
    }

    // ==================================================================
    // Screenshots
    // ==================================================================

    /** Switches screenshots on. The site name goes into the file names, e.g. "bmw.com". */
    public void enableScreenshots(String siteName) {
        this.screenshotSite = siteName;
    }

    /** Saves a screenshot for this step if screenshots are on; does nothing otherwise. */
    public void screenshot(String step) {
        if (screenshotSite != null) {
            Screenshots.take(driver, screenshotSite, step);
        }
    }

    // ==================================================================
    // Step 0: is the URL itself valid?
    // ==================================================================

    /**
     * Selenium cannot read HTTP status codes, so check the URL with plain Java first.
     * This tells "broken link" apart from "valid link but blocked by cookies/CAPTCHA".
     *
     * @return the HTTP status code, or -1 if the host could not be reached at all
     */
    public static int getStatusCode(String url) {
        try {
            int code = request(url, "HEAD");      // HEAD = headers only, faster than GET
            if (code == 405) {                    // some servers refuse HEAD -> retry with GET
                code = request(url, "GET");
            }
            return code;
        } catch (Exception e) {
            return -1;                            // DNS failure, timeout, malformed URL...
        }
    }

    private static int request(String url, String method) throws Exception {
        HttpURLConnection con = (HttpURLConnection) URI.create(url).toURL().openConnection();
        con.setRequestMethod(method);
        con.setRequestProperty("User-Agent", "Mozilla/5.0"); // Java's default agent is often rejected
        con.setConnectTimeout(8000);
        con.setReadTimeout(8000);
        int code = con.getResponseCode();
        con.disconnect();
        return code;
    }

    // ==================================================================
    // a) Cookies
    // ==================================================================

    /**
     * Clicks "Accept all" on a cookie banner if one shows up within the timeout.
     * Looks in the main page (including shadow DOM) first, then inside every visible iframe.
     *
     * @return where the button was found, e.g. "main page (inside shadow DOM)", or null
     */
    public String acceptCookieBanner(Duration timeout) {
        long end = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < end) {   // banners often appear a few seconds late
            String where = clickAcceptButton("main page");
            if (where != null) {
                return where;
            }
            for (WebElement frame : driver.findElements(By.tagName("iframe"))) {
                try {
                    if (!frame.isDisplayed()) {
                        continue;                    // hidden iframes (ads, trackers) are skipped
                    }
                    driver.switchTo().frame(frame);
                    where = clickAcceptButton("iframe");
                    if (where != null) {
                        return where;
                    }
                } catch (WebDriverException ignored) {
                    // frame disappeared while we looked at it; try the next one
                } finally {
                    driver.switchTo().defaultContent(); // always come back to the main page
                }
            }
            sleep(500);
        }
        return null;
    }

    private String clickAcceptButton(String context) {
        try {
            Object found = js.executeScript(FIND_ACCEPT_BUTTON_JS, ACCEPT_TEXT_PATTERNS);
            if (!(found instanceof List<?> result) || result.size() < 3) {
                return null;
            }
            WebElement button = (WebElement) result.get(0);
            boolean inShadowDom = Boolean.TRUE.equals(result.get(1));
            screenshot("cookie-banner-found");       // proof of the banner, before it disappears
            try {
                button.click();
            } catch (ElementClickInterceptedException e) {
                jsClick(button);                     // something overlaps the button
            } catch (ElementNotInteractableException e) {
                jsClick(button);
            }
            String where = context + (inShadowDom ? " (inside shadow DOM)" : "");
            System.out.println("Clicked \"" + result.get(2) + "\" in " + where);
            return where;
        } catch (StaleElementReferenceException | JavascriptException e) {
            return null;                             // page re-rendered; the next loop round retries
        }
    }

    private void jsClick(WebElement element) {
        js.executeScript("arguments[0].click();", element);
    }

    /**
     * Selenium 4's built-in way into a shadow root, for when you know the host tag.
     * Find it in DevTools: the Elements tab shows "#shadow-root (open)" under the host.
     * Only CSS selectors work inside a shadow root - XPath does not.
     */
    public void clickInsideShadowRoot(String hostCss, String buttonCss) {
        SearchContext shadowRoot = driver.findElement(By.cssSelector(hostCss)).getShadowRoot();
        shadowRoot.findElement(By.cssSelector(buttonCss)).click();
    }

    /**
     * Last resort when the banner has no usable button: delete it with JavaScript.
     * This does not record consent, so the banner comes back on reload.
     *
     * @return how many elements were removed
     */
    public long removeCookieBannerWithJs() {
        Object removed = js.executeScript(REMOVE_BANNER_JS);
        return removed instanceof Number ? ((Number) removed).longValue() : 0;
    }

    /** Too many or corrupted cookies make the server answer 400 "Request Header Or Cookie Too Large". */
    public boolean isCookieOverloadError() {
        String page = driver.getPageSource().toLowerCase();
        return page.contains("cookie too large")
                || page.contains("request header or cookie")
                || page.contains("400 bad request");
    }

    /** Deletes cookies for the current site (plus browser storage) and reloads the page. */
    public void clearCookiesAndReload() {
        System.out.println("Cookies before clearing: " + cookieCount());
        driver.manage().deleteAllCookies();          // only affects the site currently open
        try {
            js.executeScript("window.localStorage.clear(); window.sessionStorage.clear();");
        } catch (WebDriverException ignored) {
            // some pages do not allow storage access
        }
        driver.navigate().refresh();
        System.out.println("Cookies after reload: " + cookieCount());
    }

    /** Number of cookies the current site has set in the browser. */
    public int cookieCount() {
        return driver.manage().getCookies().size();
    }

    /**
     * If you know the site's consent cookie (DevTools > Application > Cookies after accepting
     * once by hand), set it so the banner never appears. Be on that site before calling this.
     */
    public void addCookieAndReload(String name, String value) {
        driver.manage().addCookie(new Cookie(name, value));
        driver.navigate().refresh();
    }

    // ==================================================================
    // b) CAPTCHA
    // ==================================================================

    /** True if a visible CAPTCHA (widget, image CAPTCHA or "checking your browser" page) is shown. */
    public boolean isCaptchaPresent() {
        return anyVisible(CAPTCHA_ELEMENTS) || isCloudflarePage() || driver.getTitle().toLowerCase().contains("captcha");
    }

    /** Names the kind of CAPTCHA on the page, for the report. */
    public String describeCaptcha() {
        if (anyVisible(By.cssSelector("iframe[src*='recaptcha'], .g-recaptcha"))) {
            return "Google reCAPTCHA";
        }
        if (anyVisible(By.cssSelector("iframe[src*='hcaptcha'], .h-captcha"))) {
            return "hCaptcha";
        }
        if (isCloudflarePage() || anyVisible(By.cssSelector("iframe[src*='challenges.cloudflare.com']"))) {
            return "Cloudflare check";
        }
        return "image/text CAPTCHA";
    }

    private boolean isCloudflarePage() {
        String title = driver.getTitle().toLowerCase();
        return title.contains("just a moment") || title.contains("attention required");
    }

    private boolean anyVisible(By locator) {
        for (WebElement element : driver.findElements(locator)) {
            try {
                String src = String.valueOf(element.getDomAttribute("src"));
                // invisible reCAPTCHA / v3 badges load on many normal pages - ignore those
                if (element.isDisplayed() && !src.contains("size=invisible")) {
                    return true;
                }
            } catch (StaleElementReferenceException ignored) {
                // element replaced while checking; it is checked again next time
            }
        }
        return false;
    }

    /**
     * Clicks a link or button by its text (exact match first, then "contains").
     * Used to reach the login page, where the CAPTCHA usually is.
     * If the link opens a new tab, the driver switches to it.
     */
    public boolean clickLinkByText(String text) {
        String t = text.toLowerCase();
        List<String> xpaths = List.of(
                "//*[self::a or self::button][" + LOWER_TEXT + "='" + t + "']",
                "//*[self::a or self::button][contains(" + LOWER_TEXT + ",'" + t + "')]");
        Set<String> tabsBefore = driver.getWindowHandles();
        for (String xpath : xpaths) {
            for (WebElement link : driver.findElements(By.xpath(xpath))) {
                try {
                    if (link.isDisplayed()) {
                        System.out.println("Clicking \"" + text + "\" link to reach the login page");
                        link.click();
                        sleep(1500);
                        for (String tab : driver.getWindowHandles()) {
                            if (!tabsBefore.contains(tab)) {
                                driver.switchTo().window(tab);   // link opened a new tab
                            }
                        }
                        return true;
                    }
                } catch (StaleElementReferenceException | ElementNotInteractableException ignored) {
                    // try the next match
                }
            }
        }
        return false;
    }

    /** Waits for a CAPTCHA to show up (e.g. after the login page loads). */
    public boolean waitForCaptchaToAppear(Duration timeout) {
        try {
            new WebDriverWait(driver, timeout)
                    .ignoring(StaleElementReferenceException.class)
                    .until(d -> isCaptchaPresent());
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    /**
     * Semi-automation: pause so a PERSON solves the CAPTCHA in the open browser window,
     * then carry on automatically. Done when a CAPTCHA token is filled in or the CAPTCHA
     * is gone (for a login page: the person logged in and the page moved on).
     */
    public boolean waitForHumanToSolveCaptcha(Duration timeout) {
        System.out.println(">>> Solve the CAPTCHA in the browser within " + timeout.toSeconds() + " seconds.");
        System.out.println(">>> On a login page: type your own username, password and the CAPTCHA text,");
        System.out.println(">>> then press Login. The script never types or stores your password.");
        try {
            new WebDriverWait(driver, timeout, Duration.ofSeconds(1))
                    .ignoring(StaleElementReferenceException.class)
                    .ignoring(JavascriptException.class)
                    .until(d -> captchaTokenFilled() || !isCaptchaPresent());
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    /** reCAPTCHA, hCaptcha and Turnstile put a token in a hidden field once solved. */
    private boolean captchaTokenFilled() {
        Object token = js.executeScript(
                "var f = document.querySelector(\"[name='g-recaptcha-response'],"
                        + "[name='h-captcha-response'],[name='cf-turnstile-response']\");"
                        + "return f ? f.value : '';");
        return token != null && !token.toString().isEmpty();
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
