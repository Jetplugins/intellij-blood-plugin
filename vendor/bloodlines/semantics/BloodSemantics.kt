// Modified by JetPlugins for Blood Pro, IntelliJ Platform 252 and shared document PSI.
// Copyright 2026 Stanislav Yurin, AI Security Engineering LLC d/b/a Skanavi
// SPDX-License-Identifier: Apache-2.0

package dev.jetplugins.blood.engine.semantics

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import dev.jetplugins.blood.engine.psi.BloodFile
import dev.jetplugins.blood.engine.psi.BloodReferenceExprImpl
import dev.jetplugins.blood.engine.resolve.BloodProjectIndex
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Public facade for Blood's native semantic model.
 *
 * Callers must already be inside a read action (as with name resolution).
 * All results are computed from the current PSI and the cached per-file /
 * project semantic models; no compiler or language server is invoked.
 */
object BloodSemantics {

    // Scope the cache to the referencing file so temporary completion copies and
    // their inferred types can be collected independently of the project.
    private fun semantics(file: BloodFile): BloodFileSemantics =
        CachedValuesManager.getCachedValue(file) {
            CachedValueProvider.Result.create(
                BloodFileSemantics(file, BloodProjectIndex.forProject(file.project)),
                file,
                PsiModificationTracker.MODIFICATION_COUNT,
                ProjectRootModificationTracker.getInstance(file.project),
                DumbService.getInstance(file.project).modificationTracker,
            )
        }

    fun <R> withSession(file: BloodFile, action: (BloodSemanticSession) -> R): R =
        semantics(file).withSession(action)

    internal fun cachedTarget(
        file: BloodFile,
        element: PsiElement,
        resolve: (BloodSemanticSession) -> PsiElement?,
    ): PsiElement? {
        val semantics = semantics(file)
        semantics.targets[element]?.let { return it.element }
        val target = semantics.withSession(resolve)
        semantics.targets[element] = BloodFileSemantics.Target(target)
        return target
    }

    /**
     * Tolerant member name access for `FIELD_DECL`, `VARIANT_DECL` and
     * `OP_DECL` composites. Returns the member's named element if the parser
     * exposes it as [com.intellij.psi.PsiNamedElement], otherwise its
     * identifier leaf.
     */
    fun memberNameElement(composite: PsiElement, expectedName: String? = null): PsiElement? =
        BloodMemberNames.nameElement(composite, expectedName)

    /** The semantic name of a member composite, tolerant of plain leaves and named elements. */
    fun memberName(composite: PsiElement): String? = BloodMemberNames.nameOf(composite)

    /** Infers the value type of [reference] in its current expression context. */
    fun inferTypeAt(reference: BloodReferenceExprImpl): BloodType? {
        val file = reference.containingFile as? BloodFile ?: return null
        return withSession(file) { it.inference.inferReferenceType(reference) }
    }

    /**
     * Resolves a named field label (a plain label leaf in a struct literal or
     * struct/variant pattern) to its field declaration on the inferred owner
     * type. Returns `null` for unknown/ambiguous owners.
     */
    fun resolveFieldLabelTarget(labelElement: PsiElement): PsiElement? {
        val file = labelElement.containingFile as? BloodFile ?: return null
        return withSession(file) { it.inference.resolveFieldLabelTarget(labelElement) }
    }

    /**
     * Infers the type of a parameter or pattern/`let` binder from its explicit
     * annotation or initializer (`let p = Point { ... }`, `for x in xs`).
     */
    fun inferBindingType(element: PsiElement): BloodType? {
        val file = element.containingFile as? BloodFile ?: return null
        return withSession(file) { it.inference.inferBindingType(element) }
    }
}

/** Results derived from one state of [file] and one project snapshot. */
internal class BloodFileSemantics(private val file: BloodFile, private val snapshot: BloodProjectIndex?) {
    class Target(val element: PsiElement?)

    // Keep at most one idle inference graph, even after concurrent highlighting passes.
    private val idleSession = AtomicReference<BloodSemanticSession>()
    val targets = ConcurrentHashMap<PsiElement, Target>()

    fun <R> withSession(action: (BloodSemanticSession) -> R): R {
        val session = idleSession.getAndSet(null) ?: BloodSemanticSession(file, snapshot)
        val result = action(session)
        // A session interrupted by an exception is dropped.
        idleSession.compareAndSet(null, session)
        return result
    }
}
