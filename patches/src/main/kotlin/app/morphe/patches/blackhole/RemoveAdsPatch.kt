package app.morphe.patches.blackhole

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fingerprint
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction20t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

val COMPATIBILITY_BLACKHOLE = Compatibility(
    name = "BlackHole",
    packageName = "com.fawazapp.blackhole",
)

// 1. Home->A()Z (blocks banners and interstitials)
private val isSubscribedFingerprint = fingerprint {
    returns("Z")
    parameters()
    strings("MyPreferences", "expiryTime")
    custom { _, classDef ->
        classDef.type == "Lcom/fawazapp/blackhole/Home;"
    }
}

// 2. cu2->run()V (shows "Active" status on RemoveAds screen)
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
    compatibleWith(COMPATIBILITY_BLACKHOLE)

    execute {
        // 1. Always return true in Home->A()Z
        isSubscribedFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """.trimIndent(),
        )

        // 2. Force cmp-long result to 0 so `if-lez` always jumps to the active-subscription branch
        removeAdsUiFingerprint.method.apply {
            val cmpIndex = implementation!!.instructions.indexOfFirst {
                it.opcode == Opcode.CMP_LONG
            }
            val cmpReg = (implementation!!.instructions.elementAt(cmpIndex) as ThreeRegisterInstruction).registerA

            replaceInstruction(cmpIndex, "const/4 v$cmpReg, 0x0")
        }

        // 3. Replace `if-nez` with `goto/16` to the same target so :cond_62 doesn't bypass it
        restoreSubscriptionFingerprint.method.apply {
            val instructions = implementation!!.instructions.toList()
            val prefStringIndex = instructions.indexOfFirst {
                it.opcode == Opcode.CONST_STRING &&
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "MyPreferences"
            }
            val ifNezIndex = (prefStringIndex downTo 0).first {
                instructions[it].opcode == Opcode.IF_NEZ
            }
            val target = (instructions[ifNezIndex] as BuilderInstruction21t).target

            implementation!!.replaceInstruction(
                ifNezIndex,
                BuilderInstruction20t(Opcode.GOTO_16, target),
            )
        }
    }
}
