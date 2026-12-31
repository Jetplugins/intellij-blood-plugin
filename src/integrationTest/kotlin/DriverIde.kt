import com.intellij.ide.starter.ide.IdeDownloader
import com.intellij.ide.starter.ide.installer.IdeInstallerFile
import com.intellij.ide.starter.ide.installer.StandardInstaller
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import java.nio.file.Files
import java.nio.file.Path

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
