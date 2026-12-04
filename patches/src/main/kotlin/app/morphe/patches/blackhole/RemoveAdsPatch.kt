package app.morphe.patches.blackhole

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fingerprint
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction

private val isSubscribedFingerprint = fingerprint {
    returns("Z")
    parameters()
    strings("MyPreferences", "expiryTime")
    custom { _, classDef ->
        classDef.type == "Lcom/fawazapp/blackhole/Home;"
    }
}

private val removeAdsUiFingerprint = fingerprint {
    returns("V")
    parameters()
    strings(
        "No purchasable subscription offer for remove_ads",
        "MyPreferences",
        "expiryTime",
    )
}

// 3. vz1->run()V (prevents onResume from clearing expiryTime & resetting UI)
private val restoreSubscriptionFingerprint = fingerprint {
    returns("V")
    parameters()
    strings(
        "Error restoring subscription",
        "remove_ads",
        "expiryTime",
    )
}

@Suppress("unused")
val removeAdsPatch = bytecodePatch(
    name = "Remove ads",
    description = "Disables ads and marks the remove_ads subscription as active.",
) {
    compatibleWith("com.fawazapp.blackhole")

    execute {
        
        isSubscribedFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """.trimIndent(),
        )

        removeAdsUiFingerprint.method.apply {
            val cmpIndex = implementation!!.instructions.indexOfFirst {
                it.opcode == Opcode.CMP_LONG
            }
            val cmpReg = (implementation!!.instructions.elementAt(cmpIndex) as ThreeRegisterInstruction).registerA

            replaceInstruction(cmpIndex, "const/4 v$cmpReg, 0x0")
        }
        
        restoreSubscriptionFingerprint.method.apply {
            val instructions = implementation!!.instructions.toList()
            val prefStringIndex = instructions.indexOfFirst {
                it.opcode == Opcode.CONST_STRING && it.toString().contains("MyPreferences")
            }
            val ifNezIndex = (prefStringIndex downTo 0).first {
                instructions[it].opcode == Opcode.IF_NEZ
            }
            val flagReg = (instructions[ifNezIndex] as OneRegisterInstruction).registerA

            addInstruction(ifNezIndex, "const/4 v$flagReg, 0x1")
        }
    }
}
