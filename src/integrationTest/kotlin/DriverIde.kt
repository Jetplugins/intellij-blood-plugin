import com.intellij.driver.client.Driver
import com.intellij.driver.client.service
import com.intellij.driver.sdk.*
import com.intellij.ide.starter.ide.IdeDownloader
import com.intellij.ide.starter.ide.installer.IdeInstallerFile
import com.intellij.ide.starter.ide.installer.StandardInstaller
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

// The 262 driver's waitForIndicators expects kotlin.Pair but 252 returns IntelliJ Pair.
// Wait for the same ten seconds of stable smart mode using the baseline's DumbService.
internal fun Driver.waitForBloodProject() {
    waitForProjectOpen(120.seconds)
    val indexing = service(BloodDumb::class, singleProject())
    var readySince = TimeSource.Monotonic.markNow()
    waitFor("Project indexing settled", 120.seconds) {
        if (indexing.isDumb()) readySince = TimeSource.Monotonic.markNow()
        readySince.elapsedNow() >= 10.seconds
    }
}

/**
 * Allow desktop checks to reuse the exact baseline installer when release lookup is unavailable.
 */
internal fun driverIde(): IdeInfo {
    val baseline = IdeInfo.IdeaUltimate.copy(version = "2025.2", buildNumber = "")
    val installer = System.getenv("BLOOD_UI_INSTALLER")?.let { Path.of(it) } ?: return baseline
    val build = "252.23892.409"
    require(
        Files.isRegularFile(installer) && installer.fileName.toString().startsWith("ideaIU-$build")
    ) {
        "BLOOD_UI_INSTALLER must point to the IntelliJ IDEA Ultimate $build installer"
    }
    return baseline.copy(
        getInstaller = {
            StandardInstaller(
                object : IdeDownloader {
                    override fun downloadIdeInstaller(ideInfo: IdeInfo, installerDirectory: Path) =
                        IdeInstallerFile(installer, build)
                }
            )
        }
    )
}
