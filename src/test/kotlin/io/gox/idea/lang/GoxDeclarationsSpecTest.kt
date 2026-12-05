package io.gox.idea.lang

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 同文件声明扫描的单测：resolve 依赖的正确性基础。
 * 纯 JUnit（不依赖平台），只验证 GoxLexer 分类驱动的声明判定。
 */
class GoxDeclarationsSpecTest {

    private fun src() = """
package main

import "fmt"

pub enum color { red, green, blue }
type Status int
type Point struct { X int; Y int }

pub func greet(name string) string {
    msg := fmt.Sprintf("hi %s", name)
    return msg
}

func main() {
    c := color.red
    fmt.Println(greet("gox"), p, c, view)
}
""".trimIndent().replace("\r\n", "\n") + "\n"

    private fun offsetOf(snippet: String): Int = src().indexOf(snippet)

    @Test
    fun functionCallResolvesToDeclaration() {
        val src = src()
        // 调用处 greet（fmt.Println(greet("gox")...)）
        val call = offsetOf("greet(\"gox\")")
        val decl = offsetOf("pub func greet")
        val declNameOffset = src.indexOf("greet", decl)
        assertEquals(declNameOffset, GoxDeclarations.findDeclarationOffset(src, "greet", call))
    }

    @Test
    fun declarationResolvesToSelf() {
        val src = src()
        val declNameOffset = src.indexOf("greet", offsetOf("pub func greet"))
        assertEquals(declNameOffset, GoxDeclarations.findDeclarationOffset(src, "greet", declNameOffset))
    }

    @Test
    fun typeUsageResolvesToTypeDecl() {
        val src = src()
        val usage = src.indexOf("Point{X: 1")
        val decl = src.indexOf("type Point")
        val declNameOffset = src.indexOf("Point", decl)
        assertEquals(declNameOffset, GoxDeclarations.findDeclarationOffset(src, "Point", usage))
    }

    @Test
    fun enumMemberUsageResolvesToMember() {
        val src = src()
        val usage = src.indexOf("color.red")
        val decl = src.indexOf("red,", offsetOf("pub enum"))
        assertEquals(decl, GoxDeclarations.findDeclarationOffset(src, "red", usage))
    }

    @Test
    fun unknownNameReturnsNull() {
        assertEquals(null, GoxDeclarations.findDeclarationOffset(src(), "no_such", 0))
    }
}
