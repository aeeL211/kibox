package aeeL.mods.util

import java.util.ArrayList
import java.util.List

/**
 * Builds every log line, the session header, and the crash tree. The class is
 * pure Kotlin so the unit tests run without Android.
 */
internal object LogFormatter {

    private const val INDENT = "         "
    private const val CONTINUE = "│   "
    private const val BLANK = "    "

    fun entry(time: String, level: Char, tag: String, message: String?): String {
        val out = StringBuilder(160)
        out.append(time).append(' ').append(level).append('/').append(tag)
        out.append(": ").append(message ?: "")
        return out.toString()
    }

    /** First line of a crash block: the thread is a field at the end. */
    fun crashEntry(time: String, thread: String, title: String): String =
        entry(time, 'F', "CRASH", "$title thread=$thread")

    fun dateHeader(prefix: String, date: String, suffix: String): String = prefix + date + suffix

    /**
     * Returns the exception title first, then the tree lines without the
     * timestamp prefix. App frames are printed in full, framework frames are
     * counted, and the cause chain is nested under the line that names it.
     */
    fun javaCrash(throwable: Throwable?, appPrefix: String): MutableList<String> {
        val out = ArrayList<String>()
        if (throwable == null) {
            out.add("Unknown")
            return out
        }
        val root = node(throwable, appPrefix, "")
        out.add(root.text)
        render(root, INDENT, out)
        return out
    }

    private fun node(throwable: Throwable, appPrefix: String, prefix: String): Node {
        val node = Node(prefix + title(throwable))
        for (element in throwable.stackTrace) {
            if (isApp(element, appPrefix)) {
                node.children.add(Node(frame(element)))
            }
        }
        val framework = countFramework(throwable, appPrefix)
        if (framework > 0) {
            node.children.add(Node("+$framework framework frames"))
        }

        val cause = throwable.cause
        if (cause != null && cause !== throwable) {
            node.children.add(node(cause, appPrefix, "caused by "))
        }
        return node
    }

    private fun countFramework(throwable: Throwable, appPrefix: String): Int {
        var count = 0
        for (element in throwable.stackTrace) {
            if (!isApp(element, appPrefix)) {
                count++
            }
        }
        return count
    }

    private fun isApp(element: StackTraceElement, appPrefix: String): Boolean {
        val name = element.className
        return name == appPrefix || name.startsWith("$appPrefix.")
    }

    private fun frame(element: StackTraceElement): String {
        val location = when {
            element.isNativeMethod -> "Native Method"
            element.fileName == null -> "Unknown Source"
            element.lineNumber >= 0 -> element.fileName + ":" + element.lineNumber
            else -> element.fileName
        }
        return simpleName(element.className) + "." + element.methodName +
            " (" + location + ")"
    }

    private fun title(throwable: Throwable): String {
        val name = simpleName(throwable.javaClass.name)
        val message = throwable.message
        return if (message.isNullOrEmpty()) name else "$name: $message"
    }

    private fun simpleName(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot < 0) name else name.substring(dot + 1)
    }

    private fun render(parent: Node, indent: String, out: MutableList<String>) {
        for (i in parent.children.indices) {
            val last = i == parent.children.size - 1
            val child = parent.children[i]
            val line = StringBuilder(160)
            line.append(indent).append(if (last) "└ " else "├ ").append(child.text)
            out.add(line.toString())
            render(child, indent + if (last) BLANK else CONTINUE, out)
        }
    }

    private class Node(val text: String) {
        val children = ArrayList<Node>()
    }
}
