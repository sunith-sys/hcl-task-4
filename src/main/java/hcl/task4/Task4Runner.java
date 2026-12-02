package hcl.task4;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HCL Task 4 - runs the cookie and CAPTCHA scenarios on real sites and prints a summary.
 *
 * Program arguments (optional):
 *   (none)     run everything
 *   cookies    only part (a) - car brand and motorsport sites
 *   captcha    only part (b) - KL University ERP
 *   <url>      run both checks on any URL you pass
 */
public class Task4Runner {

    // Screenshot option: true = save a screenshot at every step (page opened, cookie banner
    // found, cookies accepted, CAPTCHA shown, CAPTCHA solved / not solved, errors).
    // Saved in the project folder under screenshots/run_<date>_<time>/. Set to false to turn off.
    static final boolean TAKE_SCREENSHOTS = true;

    // (a) Sites with heavy cookie banners. Outside Europe some sites skip the banner;
    //     the EU versions (https://www.bmw.de, https://www.mercedes-benz.de) usually show it.
    static final List<String> COOKIE_SITES = List.of(
            "https://www.bmw.com",
            "https://www.mercedes-benz.com",
            "https://www.formula1.com",
            "https://www.mercedesamgf1.com");

    // (b) Site with a CAPTCHA on its login page. If "Login" on the home page only opens a
    //     menu, paste the login page's own URL here (or pass it as the program argument).
    static final String CAPTCHA_SITE = "https://newerp.kluniversity.in/";

    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "all";
        Map<String, String> results = new LinkedHashMap<>();

        if (mode.startsWith("http")) {
            results.put(mode + "  [cookies]", cookieScenario(mode));
            results.put(mode + "  [captcha]", captchaScenario(mode));
        } else {
            if (!mode.equals("captcha")) {
                for (String site : COOKIE_SITES) {
                    results.put(site, cookieScenario(site));
                }
            }
            if (!mode.equals("cookies")) {
                results.put(CAPTCHA_SITE, captchaScenario(CAPTCHA_SITE));
            }
        }

        System.out.println("\n======================= TASK 4 SUMMARY =======================");
        results.forEach((site, result) -> System.out.printf("%-36s %s%n", site, result));
        if (TAKE_SCREENSHOTS) {
            System.out.println("\nScreenshots saved in: " + Screenshots.RUN_FOLDER.toAbsolutePath());
        }
    }

    // ------------------------------------------------------------------
    // (a) URL is valid but gives many cookies
    // ------------------------------------------------------------------
    static String cookieScenario(String url) {
        System.out.println("\n===== (a) COOKIES: " + url + " =====");
        String broken = brokenLinkMessage(url);
        if (broken != null) {
            return broken;
        }

        WebDriver driver = newDriver();   // fresh browser = no old cookies
        try {
            return cookieChecks(driver, url);
        } catch (WebDriverException e) {
            errorScreenshot(driver, url);
            return "FAIL - " + e.getClass().getSimpleName();
        } finally {
            driver.quit();
        }
    }

    /** The actual cookie steps; takes the driver as a parameter so it can be reused or tested. */
    static String cookieChecks(WebDriver driver, String url) {
        UrlAccessHandler handler = newHandler(driver, url);
        driver.get(url);
        handler.screenshot("page-opened");

        boolean cleared = false;
        if (handler.isCookieOverloadError()) {
            handler.screenshot("cookie-error-400");
            System.out.println("Server rejected our cookies - clearing them and reloading.");
            handler.clearCookiesAndReload();
            handler.screenshot("after-clearing-cookies");
            cleared = true;
        }

        int before = handler.cookieCount();
        // takes the "cookie-banner-found" screenshot itself, just before clicking
        String where = handler.acceptCookieBanner(Duration.ofSeconds(10));
        String result;
        if (where != null) {
            UrlAccessHandler.sleep(2000);          // sites set more cookies right after consent
            handler.screenshot("cookies-accepted");
            int after = handler.cookieCount();
            System.out.println("Cookies: " + before + " before accepting, " + after + " after.");
            result = "PASS - banner accepted in " + where + " (cookies " + before + " -> " + after + ")";
        } else {
            handler.screenshot("no-accept-button-found");
            if (handler.removeCookieBannerWithJs() > 0) {
                handler.screenshot("banner-removed-with-js");
                result = "PASS - banner had no usable button, removed with JavaScript";
            } else {
                result = "PASS - page opened, no cookie banner shown (common outside Europe)";
            }
        }

        if (cleared) {
            result += " [old cookies were rejected (HTTP 400) - cleared and reloaded]";
        }
        String title = driver.getTitle();
        System.out.println("Title: " + title + " | URL: " + driver.getCurrentUrl());
        return title.isBlank() ? "FAIL - page opened but is empty" : result;
    }

    // ------------------------------------------------------------------
    // (b) URL is valid but expects a CAPTCHA
    // ------------------------------------------------------------------
    static String captchaScenario(String url) {
        System.out.println("\n===== (b) CAPTCHA: " + url + " =====");
        String broken = brokenLinkMessage(url);
        if (broken != null) {
            return broken;
        }

        WebDriver driver = newDriver();
        try {
            return captchaChecks(driver, url, Duration.ofMinutes(2));
        } catch (WebDriverException e) {
            errorScreenshot(driver, url);
            return "FAIL - " + e.getClass().getSimpleName();
        } finally {
            driver.quit();
        }
    }

    /** The actual CAPTCHA steps; takes the driver as a parameter so it can be reused or tested. */
    static String captchaChecks(WebDriver driver, String url, Duration timeToSolve) {
        UrlAccessHandler handler = newHandler(driver, url);
        driver.get(url);
        handler.screenshot("page-opened");
        handler.acceptCookieBanner(Duration.ofSeconds(2));   // clear a banner if there is one

        // The CAPTCHA is normally on the login page - open it if we are not there yet.
        if (!handler.isCaptchaPresent() && handler.clickLinkByText("login")) {
            handler.waitForCaptchaToAppear(Duration.ofSeconds(10));
            handler.screenshot("login-page");
        }
        if (!handler.isCaptchaPresent()) {
            handler.screenshot("no-captcha-found");
            return "PASS - page opened, no CAPTCHA found (if the login page has one, use the login page URL)";
        }

        String type = handler.describeCaptcha();
        handler.screenshot("captcha-shown");
        System.out.println("CAPTCHA found: " + type + " on " + driver.getCurrentUrl());
        System.out.println("The script will NOT solve it - CAPTCHAs exist to block automation.");

        if (!handler.waitForHumanToSolveCaptcha(timeToSolve)) {
            handler.screenshot("captcha-not-solved");
            // In TestNG: throw new org.testng.SkipException("Blocked by CAPTCHA");
            return "SKIPPED - blocked by " + type + " (site works; automation not allowed past it)";
        }
        handler.screenshot("captcha-solved");
        System.out.println("Got past the CAPTCHA. Title: " + driver.getTitle());
        return "PASS - " + type + " solved by a person, reached \"" + driver.getTitle() + "\"";
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    /** Creates the helper and switches screenshots on when TAKE_SCREENSHOTS is true. */
    private static UrlAccessHandler newHandler(WebDriver driver, String url) {
        UrlAccessHandler handler = new UrlAccessHandler(driver);
        if (TAKE_SCREENSHOTS) {
            handler.enableScreenshots(Screenshots.siteName(url));
        }
        return handler;
    }

    /** Screenshot of whatever the browser shows when something goes wrong. */
    private static void errorScreenshot(WebDriver driver, String url) {
        if (TAKE_SCREENSHOTS) {
            Screenshots.take(driver, Screenshots.siteName(url), "error");
        }
    }

    /** Step 0: returns a FAIL message if the link itself is broken, otherwise null. */
    static String brokenLinkMessage(String url) {
        int status = UrlAccessHandler.getStatusCode(url);
        System.out.println("HTTP status: " + status);
        if (status == -1) {
            return "FAIL - site unreachable (DNS / network / timeout)";
        }
        if (status == 404 || status == 410 || (status >= 500 && status != 503)) {
            return "FAIL - broken link (HTTP " + status + ")";
        }
        if (status == 403 || status == 429 || status == 503) {
            System.out.println("Plain request was blocked - usually bot protection, not a broken link. "
                    + "Trying a real browser...");
        }
        return null;
    }

    private static WebDriver newDriver() {
        ChromeOptions options = new ChromeOptions();
        Map<String, Object> prefs = new HashMap<>();
        prefs.put("profile.default_content_setting_values.cookies", 1); // 1 = allow cookies, 2 = block
        prefs.put("intl.accept_languages", "en-GB,en");                // ask sites for English buttons
        options.setExperimentalOption("prefs", prefs);
        options.addArguments("--start-maximized");
        // A saved profile where you already accepted cookies / passed the CAPTCHA makes both
        // appear less often:  options.addArguments("--user-data-dir=C:/selenium-profile");
        return new ChromeDriver(options);
    }
}
