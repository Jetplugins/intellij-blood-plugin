package dev.jetplugins.blood

import com.intellij.psi.*
import dev.jetplugins.blood.generated.BloodTypes as T

/** Resolve types without executing the compiler or requiring LSP startup. */
internal object MemberTypes {
    private val typeHead = Regex("""[A-Za-z_]\w*(?:\.\w+)*""")

    fun read(node: PsiElement?): String? {
        if (node !is NameNode) return null
        val text = node.containingFile.text
        val first =
            typeHead.find(text, node.textOffset)?.takeIf { it.range.first == node.textOffset }
                ?: return null
        var end = first.range.last + 1
        if (text.getOrNull(end) == '<') {
            var depth = 0
            do {
                when (text.getOrNull(end++)) {
                    '<' -> depth++
                    '>' -> depth--
                    null,
                    '{',
                    '}' -> return null
                }
            } while (depth > 0 && end - first.range.first < 4096)
            if (depth != 0) return null
        }
        return text.substring(node.textOffset, end)
    }

    fun base(type: String) = type.substringBefore('<').substringAfterLast('.')

    fun fields(type: NameNode): List<NameNode> {
        val block = type.body() ?: return emptyList()
        return block.children.filterIsInstance<NameNode>().filter {
            it.kind in setOf("field", "variant")
        } +
            block.children
                .filter { it.node.elementType == T.FUNCTION }
                .flatMap { it.children.filterIsInstance<NameNode>().filter { n -> n.kind == "fn" } }
    }

    fun owner(visible: VisibleNames, type: String): NameNode? {
        val path = type.substringBefore('<')
        // A namespace can appear in hundreds of files without declaring a type of that name.
        val name = base(type)
        return (visible.local(name) + visible.external(name, typesOnly = true)).singleOrNull {
            it.kind in typeKinds &&
                ('.' !in path ||
                    it.containingFile.ns(it.textOffset) == path.substringBeforeLast('.'))
        }
    }

    private fun substitute(type: String?, decl: NameNode, actual: String): String? {
        if (type == null || '<' !in actual) return type
        val names =
            decl.parent.children
                .firstOrNull { it.node.elementType == T.GENERIC_PARAMS }
                ?.children
                ?.filterIsInstance<NameNode>()
                ?.filter { it.kind == "type parameter" } ?: return type
        val args = mutableListOf<String>()
        var depth = 0
        val part = StringBuilder()
        for (c in actual.substringAfter('<').dropLast(1)) {
            if (c == ',' && depth == 0) {
                args.add(part.toString().trim())
                part.clear()
                continue
            }
            if (c == '<') depth++
            if (c == '>') depth--
            part.append(c)
        }
        args.add(part.toString().trim())
        val mapping = names.map { it.name }.zip(args).toMap()
        return Regex("""\b\w+\b""").replace(type) { mapping[it.value] ?: it.value }
    }

    fun result(fn: NameNode): String? =
        fn.parent.nextCode()?.takeIf { it.text == "->" }?.nextCode()?.let(::read)

    fun binding(n: NameNode, visible: VisibleNames, depth: Int = 0): String? {
        if (depth > 12) return null
        val marker = (if (n.kind == "let") n.parent else n).nextCode() ?: return null
        val init = marker.nextCode() ?: return null
        if (marker.text == ":") return read(init)
        if (marker.text != "=") return null
        if (init.node.elementType == T.PATH_LITERAL) return "str"
        if (init.node.elementType == T.NUMBER)
            return Regex("[ui](8|16|32|64)$").find(init.text)?.value
        if (init.text in listOf("true", "false")) return "bool"
        if (init !is NameNode) return null
        var last: PsiElement = init
        repeat(20) {
            val next = last.nextCode()
            when {
                next != null && next.node?.elementType == T.ARGUMENTS -> last = next
                next?.text == "." && next.nextCode() is NameNode -> last = next.nextCode()!!
                else -> return expression(last, visible, depth + 1)
            }
        }
        return null
    }

    fun expression(node: PsiElement?, visible: VisibleNames, depth: Int = 0): String? {
        if (depth > 16 || node == null) return null
        val call = node.node.elementType == T.ARGUMENTS
        val id = (if (call) node.prevCode() else node) as? NameNode ?: return null
        val dot = id.prevCode()
        if (dot?.text != ".") {
            if (call)
                return visible[id.name]
                    .singleOrNull {
                        it.kind == "fn" && it.parent.children.filterIsInstance<NameNode>().size == 1
                    }
                    ?.let(::result)
            val local =
                visible.local(id.name).firstOrNull {
                    it.isLocal && it.textOffset < id.textOffset
                }
            return if (local != null) binding(local, visible, depth + 1) else id.name
        }
        val left = expression(dot.prevCode(), visible, depth + 1) ?: return null
        val owner = owner(visible, left)
        val target = member(visible, left, id.name) ?: return null
        val type = if (call) result(target) else read(target.nextCode()?.nextCode())
        return if (owner != null) substitute(type, owner, left) else type
    }

    fun traitOperations(decl: NameNode): List<NameNode> {
        if (decl.kind !in setOf("struct", "enum", "type")) return emptyList()
        return Conformance.parents(decl).flatMap(::fields).filter { it.kind == "fn" }
    }

    fun member(visible: VisibleNames, type: String, name: String): NameNode? {
        val decl = owner(visible, type)
        if (decl != null)
            fields(decl)
                .singleOrNull { it.name == name }
                ?.let {
                    return it
                }
        val companion =
            visible[name].filter {
                it.kind == "fn" && it.parent.text.startsWith("fn " + base(type) + ".")
            }
        if (companion.isNotEmpty()) return companion.singleOrNull()
        return decl?.let(::traitOperations)?.singleOrNull { it.name == name }
    }

    fun expected(place: PsiElement, visible: VisibleNames): String? {
        val before = place.prevCode()?.prevCode()
        if (before?.text == "is") return expression(before.prevCode(), visible)
        if (before?.text == "=" && before.prevCode()?.prevCode()?.text == ":")
            return before.prevCode()?.text
        val block = place.ownerBlock()
        return visible.local().firstOrNull { it.kind == "fn" && it.body() == block }?.let(::result)
    }

    fun receiver(place: PsiElement, visible: VisibleNames): String? {
        val dot = place.prevCode()?.takeIf { it.text == "." } ?: return null
        val node = dot.prevCode()
        return expression(node, visible) ?: expected(place, visible)
    }

    fun literalType(n: NameNode): String? {
        if (n.parent.node.elementType != T.BLOCK || n.prevCode()?.text !in setOf("{", ","))
            return null
        val id = n.parent.prevCode() as? NameNode ?: return null
        if (id.prevCode()?.text in setOf("if", "while", "match")) return null
        return id.name
    }

    fun field(n: NameNode): NameNode? {
        val type = literalType(n) ?: return null
        val owner = owner(VisibleNames(n), type) ?: return null
        return fields(owner).singleOrNull { it.name == n.name && it.kind == "field" }
    }
}

internal fun NameNode.shorthand() =
    nextCode()?.text in setOf(",", "}") && MemberTypes.literalType(this) != null

internal fun NameNode.expandLabel(label: String, value: String): PsiElement {
    require(valid(label) && valid(value))
    val fragment =
        PsiFileFactory.getInstance(project)
            .createFileFromText("fields.blood", BloodFileType, "$label: $value")
    val inserted = parent.addRangeBefore(fragment.firstChild, fragment.lastChild, this)
    parent.deleteChildRange(this, this)
    return inserted
}

internal fun NameNode.contract(): NameNode? {
    val block = ownerBlock() ?: return null
    if (block.parent.node.elementType == T.IMPLEMENTATION)
        return block.parent.children
            .filterIsInstance<NameNode>()
            .firstOrNull { it.nextCode()?.text == "for" }
            ?.target()
    val owner =
        containingFile.names().firstOrNull {
            it.kind in setOf("layer", "service", "trait") && it.body() == block
        } ?: return null
    if (owner.kind != "layer") return owner
    val service = block.prevCode() as? NameNode ?: return null
    return service.target()?.takeIf { it.kind == "service" }
}

internal fun NameNode.operationGroup(): List<NameNode> {
    if (kind != "fn" || ownerBlock() == null) return emptyList()
    val contract = contract() ?: return emptyList()
    return containingFile.packageFiles().flatMap { file ->
        file.names().filter {
            it.kind == "fn" &&
                it.name == name &&
                it.ownerBlock() != null &&
                it.contract() == contract
        }
    }
}
