// Modified by JetPlugins for Blood Pro, IntelliJ Platform 252 and shared document PSI.
// Copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi
// SPDX-License-Identifier: Apache-2.0

package dev.jetplugins.blood.engine.resolve

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import dev.jetplugins.blood.DeclarationIndex
import dev.jetplugins.blood.engine.psi.BloodFile
import dev.jetplugins.blood.engine.semantics.BloodImplRecord
import dev.jetplugins.blood.engine.semantics.BloodSemanticFileModel
import dev.jetplugins.blood.expressions

/**
 * Query the platform's file index under the caller's read action. Only matching files
 * need expression PSI. Keeping declaration elements in a project service would pin
 * the entire syntax tree of every file until the project closes.
 */
class BloodProjectIndex private constructor(private val project: Project) {
    private fun files(key: String): Sequence<BloodFile> =
        DeclarationIndex.files(project, key).mapNotNull { it.expressions() }

    fun qualified(name: String): List<BloodTopLevelDecl> =
        files("qualified:$name").flatMap { BloodFileModel.get(it).topLevelByQualifiedName[name].orEmpty() }.toList()

    fun named(name: String): List<BloodTopLevelDecl> =
        files("name:$name").flatMap { BloodFileModel.get(it).topLevel }.filter { it.name == name }.toList()

    fun inNamespace(namespace: String): Sequence<BloodTopLevelDecl> =
        files("namespace:$namespace").flatMap { BloodFileModel.get(it).topLevel }.filter { it.namespace == namespace }

    fun companions(owner: String): Sequence<BloodTopLevelDecl> =
        files("owner:$owner").flatMap { BloodFileModel.get(it).topLevel }.filter { it.bindingNamespace == owner }

    fun implementations(name: String): List<BloodImplRecord> =
        files("impl:$name").flatMap { BloodSemanticFileModel.get(it).impls }.filter { it.targetPath.last() == name }.toList()

    companion object {
        /** During indexing the resolver still merges the edited file's own model. */
        fun forProject(project: Project): BloodProjectIndex? =
            if (DumbService.isDumb(project)) null else BloodProjectIndex(project)

        /** File-local syntax only. Use the same qualification and raw-name rules as resolution. */
        internal fun index(file: BloodFile, add: (String) -> Unit) {
            for (decl in BloodFileModel.headers(file)) {
                add("qualified:${decl.qualifiedName}")
                add("name:${decl.name}")
                add("namespace:${decl.namespace}")
                if (decl.ownerSegments.isNotEmpty()) add("owner:${decl.bindingNamespace}")
            }
            for (impl in BloodSemanticFileModel.get(file).impls) add("impl:${impl.targetPath.last()}")
        }
    }
}
