package org.telegram.plugin

import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.commons.GeneratorAdapter

/** Подстановка шрифта распространяется на код клиента и включённых Android-библиотек. */
abstract class CustomFontVisitorFactory : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData): Boolean =
        !classData.className.startsWith("app.exteraless.fonts.") &&
        !classData.className.startsWith("android.") &&
        !classData.className.startsWith("java.")

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor {
        return object : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {
            override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor {
                val next = super.visitMethod(access, name, descriptor, signature, exceptions)
                return object : GeneratorAdapter(Opcodes.ASM9, next, access, name, descriptor) {
                    override fun visitMethodInsn(opcode: Int, owner: String, method: String, desc: String, isInterface: Boolean) {
                        val args = Type.getArgumentTypes(desc)
                        val hasTypeface = args.any { it.descriptor == "Landroid/graphics/Typeface;" }
                        val hasPaint = args.any { it.descriptor == "Landroid/graphics/Paint;" || it.descriptor == "Landroid/text/TextPaint;" }
                        val paintText = (owner == "android/graphics/Paint" || owner == "android/text/TextPaint") &&
                            method in setOf("measureText", "getTextBounds", "getTextWidths", "getFontMetrics", "getFontMetricsInt", "getFontSpacing", "getRunAdvance", "getOffsetForAdvance", "getTextRunAdvances", "getTextPath", "hasGlyph", "getTextRunCursor")
                        val canvasText = owner.startsWith("android/graphics/") && method.startsWith("drawText") && args.lastOrNull()?.descriptor == "Landroid/graphics/Paint;"
                        val textView = method in setOf("setText", "setHint", "setTextAppearance") && opcode != Opcodes.INVOKESTATIC &&
                            (owner == "android/widget/TextView" || classContext.loadClassData(owner.replace('/', '.'))?.superClasses?.contains("android.widget.TextView") == true)
                        if (hasTypeface || hasPaint || paintText || textView) {
                            val locals = args.map { newLocal(it) }
                            for (i in args.indices.reversed()) storeLocal(locals[i], args[i])
                            if (paintText) {
                                dup()
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, MANAGER, "applyPaint", "(Landroid/graphics/Paint;)Landroid/graphics/Paint;", false)
                                pop()
                            } else if (textView) {
                                dup()
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, MANAGER, "applyView", "(Landroid/widget/TextView;)V", false)
                            }
                            for (i in args.indices) {
                                loadLocal(locals[i], args[i])
                                if (args[i].descriptor == "Landroid/graphics/Paint;" || args[i].descriptor == "Landroid/text/TextPaint;") {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, MANAGER, "applyPaint", "(Landroid/graphics/Paint;)Landroid/graphics/Paint;", false)
                                    if (args[i].descriptor == "Landroid/text/TextPaint;") checkCast(args[i])
                                }
                                if (args[i].descriptor == "Landroid/graphics/Typeface;") {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, MANAGER, "resolve", "(Landroid/graphics/Typeface;)Landroid/graphics/Typeface;", false)
                                }
                            }
                        } else if (canvasText) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, MANAGER, "applyPaint", "(Landroid/graphics/Paint;)Landroid/graphics/Paint;", false)
                        }
                        super.visitMethodInsn(opcode, owner, method, desc, isInterface)
                    }
                }
            }
        }
    }
    companion object { private const val MANAGER = "app/exteraless/fonts/CustomFontManager" }
}
