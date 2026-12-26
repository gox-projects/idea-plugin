package io.gox.idea.feature

import io.gox.idea.nativebridge.GxNativeBridge

class ScratchDebugTest {
    @org.junit.Test
    fun debug() {
        val src = """package main

import "fmt"

pub type Thing int

pub func (t Thing) DoWork() int { return 0 }

func run() {
    var b Thing
    b.DoWork().bitSize()
    fmt.Println("hi")
}
"""
        GxNativeBridge.ensureLoaded()
        val uri = "file:///scratch/chain.gx"
        val open = GxNativeBridge.open(uri, src, 1, 1, 1)
        println("open=" + (open?.toString()?.take(80) ?: "null"))
        // hover 每个位置
        for (name in listOf("DoWork", "bitSize", "Println", "b")) {
            val off = src.indexOf(name)
            val before = src.substring(0, off)
            val line = before.count { it == '\n' }
            val col = off - (before.lastIndexOf('\n') + 1)
            val h = GxNativeBridge.hover(uri, line, col)
            println("hover@$name line=$line col=$col -> name=${h?.name} type=${h?.typeText} role=${h?.role}")
        }
    }
}
