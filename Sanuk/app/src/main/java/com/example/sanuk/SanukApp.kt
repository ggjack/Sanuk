package com.example.sanuk

import android.app.Application
import android.content.Context
import io.objectbox.BoxStore
import java.lang.reflect.Method

class SanukApp : Application() {
    companion object {
        lateinit var boxStore: BoxStore
            private set
    }

    override fun onCreate() {
        super.onCreate()
        initObjectBox()
    }

    private fun initObjectBox() {
        try {
            val clazz = Class.forName("com.example.sanuk.rag.MyObjectBox")
            val builderMethod: Method = clazz.getMethod("builder")
            val builder = builderMethod.invoke(null)
            val androidContextMethod = builder?.javaClass?.getMethod("androidContext", Context::class.java)
            androidContextMethod?.invoke(builder, this)
            val buildMethod = builder?.javaClass?.getMethod("build")
            val result = buildMethod?.invoke(builder)
            if (result is BoxStore) {
                boxStore = result
            }
        } catch (e: Exception) {
            // MyObjectBox not generated yet or build failed
        }
    }
}
