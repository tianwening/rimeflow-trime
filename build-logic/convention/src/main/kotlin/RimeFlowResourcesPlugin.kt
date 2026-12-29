// SPDX-FileCopyrightText: 2026 RimeFlow contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.Sync
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register

/**
 * Builds the final Android asset directory from checked-in assets plus the
 * optional pinned rime-ice resource prepared by `scripts/prepare-rime-ice.mjs`.
 */
class RimeFlowResourcesPlugin : Plugin<Project> {
    companion object {
        const val STAGE_TASK = "stageRimeFlowAssets"
        const val OVERLAY_TASK = "overlayRimeFlowAssets"
        const val PREPARE_TASK = "prepareRimeFlowAssets"
    }

    override fun apply(target: Project) {
        val generatedAssets = target.assetsDir
        val sourceAssets = target.sourceAssetsDir
        val rimeIceDir =
            target.providers.environmentVariable("RIMEFLOW_RIME_ICE_DIR").map {
                target.file(it)
            }

        val stageTask =
            target.tasks.register<Sync>(STAGE_TASK) {
                from(sourceAssets)
                into(generatedAssets)
                exclude("checksums.json")
            }
        target.tasks.findByName(OpenCCDataPlugin.INSTALL_TASK)?.also {
            stageTask.configure { dependsOn(it) }
        }

        val overlayTask =
            target.tasks.register<Copy>(OVERLAY_TASK) {
                dependsOn(stageTask)
                onlyIf { rimeIceDir.orNull != null }
                into(generatedAssets)
                from(rimeIceDir) {
                    into("shared")
                    exclude("weasel.yaml", "squirrel.yaml", ".rimeflow/**", "LICENSE")
                }
                from(rimeIceDir.map { it.resolve(".rimeflow") }) {
                    into("rimeflow")
                }
            }

        val prepareTask =
            target.tasks.register(PREPARE_TASK) {
                dependsOn(stageTask, overlayTask)
            }

        target.tasks.named(DataChecksumsPlugin.TASK).configure {
            dependsOn(prepareTask)
        }

        target.extensions.configure<ApplicationExtension> {
            sourceSets.getByName("main").assets.directories.apply {
                clear()
                add(generatedAssets.absolutePath)
            }
        }
    }
}
