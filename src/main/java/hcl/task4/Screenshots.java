package hcl.task4;

import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Saves numbered screenshots so every step of the run can be checked afterwards.
 *
 * Each run gets its own folder inside the project, for example:
 *   screenshots/run_2026-12-02_14-50-03/01_bmw.com_page-opened.png
 *   screenshots/run_2026-12-02_14-50-03/02_bmw.com_cookie-banner-found.png
 *   screenshots/run_2026-12-02_14-50-03/03_bmw.com_cookies-accepted.png
 */
public final class Screenshots {

    static final Path RUN_FOLDER = Paths.get("screenshots",
            "run_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")));

    private static int counter = 0;

    private Screenshots() {
    }

    /**
     * Takes a screenshot of what the browser window shows right now.
     *
     * @param site short site name used in the file name, e.g. "bmw.com"
     * @param step what is happening, e.g. "cookie-banner-found"
     * @return the saved file, or null if the screenshot could not be taken
     */
    public static synchronized Path take(WebDriver driver, String site, String step) {
        try {
            Files.createDirectories(RUN_FOLDER);
            counter++;
            Path file = RUN_FOLDER.resolve(String.format("%02d_%s_%s.png", counter, site, step));
            byte[] png = ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES);
            Files.write(file, png);
            System.out.println("[screenshot] " + file);
            return file;
        } catch (Exception e) {
            String reason = String.valueOf(e.getMessage()).split("\n")[0];
            System.out.println("[screenshot] could not save '" + step + "': " + reason);
            return null;
        }
    }

    /** "https://www.bmw.com/en/index.html" -> "bmw.com" (used in file names). */
    public static String siteName(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "page" : host.replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return "page";
        }
    }
}
