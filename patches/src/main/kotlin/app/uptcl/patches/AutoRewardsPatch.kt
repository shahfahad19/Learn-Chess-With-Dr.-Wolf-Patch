package patches.uptcl

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val ENTRY_POINT = "Lapp/proxma/uptcl/EntryPoint;"
private const val AUTO_CLAIM = "Lapp/proxma/uptcl/AutoClaim;"
private const val ACTIVITY = "Landroid/app/Activity;"
private const val BUNDLE = "Landroid/os/Bundle;"

@Suppress("unused")
val autoRewardsPatch = bytecodePatch(
    name = "Auto-claim daily rewards & spin wheel",
    description = "Automatically claims Daily Rewards and Spin the Wheel once a day on app open " +
        "or when mobile data/network connects, retrying on subsequent app opens until claimed.",
) {
    compatibleWith(COMPATIBILITY_UPTCL)
    extendWith("extensions/extension.mpe")

    execute {
        // 1. Hook UserActivity.onCreate right after super.onCreate(Bundle) to register the
        //    ConnectivityManager NetworkCallback and kick off any unclaimed daily tasks.
        val onCreate = userActivityOnCreateFingerprint.method
        val onCreateInsns = onCreate.instructions.toList()
        val superCall = onCreateInsns.indexOfFirst { insn ->
            insn.opcode == Opcode.INVOKE_SUPER &&
                ((insn as? ReferenceInstruction)?.reference as? MethodReference)?.let { ref ->
                    ref.name == "onCreate" &&
                        ref.parameterTypes.map { it.toString() } == listOf(BUNDLE)
                } == true
        }
        if (superCall < 0) {
            throw PatchException("UserActivity.onCreate has no invoke-super onCreate(Bundle)")
        }
        onCreate.addInstructions(
            (superCall + 1).coerceAtMost(onCreateInsns.size),
            "invoke-static {p0}, $ENTRY_POINT->onActivityCreate($ACTIVITY)V",
        )

        // 2. Resolve DailyRewardsViewModel list-fetch & direct claim entry points (bypassing ads).
        val dailyRewardsVm = mutableClassDefBy(DAILY_REWARDS_VIEW_MODEL)
        val listCoroutinePrefix = dailyRewardsListCoroutineFingerprint.method.definingClass.substringBeforeLast('$')
        val claimCoroutinePrefix = dailyRewardsClaimCoroutineFingerprint.method.definingClass.substringBeforeLast('$')

        val fetchRewardsListMethod = dailyRewardsVm.methods.singleOrNull { m ->
            AccessFlags.PUBLIC.isSet(m.accessFlags) &&
                m.parameterTypes.isEmpty() &&
                m.returnType == "V" &&
                m.implementation?.instructions?.any { insn ->
                    val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                    ref?.name == "<init>" && ref.definingClass.startsWith(listCoroutinePrefix)
                } == true
        } ?: throw PatchException("Unique fetchRewardsList method not found in $DAILY_REWARDS_VIEW_MODEL")

        val claimRewardsMethod = dailyRewardsVm.methods.singleOrNull { m ->
            AccessFlags.PUBLIC.isSet(m.accessFlags) &&
                m.parameterTypes.isEmpty() &&
                m.returnType == "V" &&
                m.implementation?.instructions?.any { insn ->
                    val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                    ref?.name == "<init>" && ref.definingClass.startsWith(claimCoroutinePrefix)
                } == true
        } ?: throw PatchException("Unique claimRewards method not found in $DAILY_REWARDS_VIEW_MODEL")

        // Hook DailyRewardsViewModel.<init> so EntryPoint holds the active ViewModel reference and
        // triggers fetchRewardsList() when today's Daily Reward latch is not yet set.
        val dailyInit = dailyRewardsVm.methods.single { it.name == "<init>" && it.parameterTypes.isEmpty() }
        val dailyInitReturn = dailyInit.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        dailyInit.addInstructions(
            dailyInitReturn,
            "invoke-static {p0}, $AUTO_CLAIM->onDailyViewModelCreated(Ljava/lang/Object;)V",
        )

        // Hook DailyRewardsViewModel$5$invoke (list collector) to trigger claimRewards() once list
        // state is populated and todayClaimedStatus != "1".
        val listCollectorClass = mutableClassDefBy("${listCoroutinePrefix}\$invoke")
        val listEmit = listCollectorClass.methods.single {
            it.returnType == "Ljava/lang/Object;" &&
                it.parameterTypes.firstOrNull()?.toString() == "Lwork/space/superapp/config/constants/BaseResult;"
        }
        val listReturnIdx = listEmit.instructions.indexOfLast { it.opcode == Opcode.RETURN_OBJECT }
        val listVmField = listCollectorClass.fields.single { it.type == DAILY_REWARDS_VIEW_MODEL }
        listEmit.addInstructions(
            listReturnIdx,
            """
                iget-object v0, p0, ${listCollectorClass.type}->${listVmField.name}:$DAILY_REWARDS_VIEW_MODEL
                invoke-static {v0}, $AUTO_CLAIM->onDailyListUpdated(Ljava/lang/Object;)V
            """.trimIndent(),
        )

        // Hook DailyRewardsViewModel$3$DateRangePickerKtExternalSyntheticLambda2 (claim collector) to
        // commit the Daily Reward latch only when responseCode == "200".
        val claimCollectorClass = mutableClassDefBy("${claimCoroutinePrefix}\$DateRangePickerKtExternalSyntheticLambda2")
        val claimEmit = claimCollectorClass.methods.single {
            it.returnType == "Ljava/lang/Object;" &&
                it.parameterTypes.firstOrNull()?.toString() == "Lwork/space/superapp/config/constants/BaseResult;"
        }
        val claimReturnIdx = claimEmit.instructions.indexOfLast { it.opcode == Opcode.RETURN_OBJECT }
        val claimVmField = claimCollectorClass.fields.single { it.type == DAILY_REWARDS_VIEW_MODEL }
        claimEmit.addInstructions(
            claimReturnIdx,
            """
                iget-object v0, p0, ${claimCollectorClass.type}->${claimVmField.name}:$DAILY_REWARDS_VIEW_MODEL
                invoke-static {v0}, $AUTO_CLAIM->onDailyClaimFinished(Ljava/lang/Object;)V
            """.trimIndent(),
        )

        // 3. Hook SpinWheelViewModel.<init>, wheel-load collector, and response handler so the wheel
        //    claims a non-"Try Again" SpinWheelChildResponse once per day and latches on "201" /
        //    "Reward Claimed".
        val spinWheelVm = mutableClassDefBy(SPIN_WHEEL_VIEW_MODEL)
        val spinInit = spinWheelVm.methods.single { it.name == "<init>" && it.parameterTypes.isEmpty() }
        val spinInitReturn = spinInit.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        spinInit.addInstructions(
            spinInitReturn,
            "invoke-static {p0}, $AUTO_CLAIM->onSpinViewModelCreated(Ljava/lang/Object;)V",
        )

        val spinLoadPrefix = spinWheelLoadCoroutineFingerprint.method.definingClass.substringBeforeLast('$')
        val spinLoadCollectorClass = mutableClassDefBy("${spinLoadPrefix}\$DateRangePickerKtExternalSyntheticLambda3")
        val spinLoadEmit = spinLoadCollectorClass.methods.single {
            it.returnType == "Ljava/lang/Object;" &&
                it.parameterTypes.firstOrNull()?.toString() == "Lwork/space/superapp/config/constants/BaseResult;"
        }
        val spinLoadReturnIdx = spinLoadEmit.instructions.indexOfLast { it.opcode == Opcode.RETURN_OBJECT }
        val spinVmField = spinLoadCollectorClass.fields.single { it.type == SPIN_WHEEL_VIEW_MODEL }
        spinLoadEmit.addInstructions(
            spinLoadReturnIdx,
            """
                iget-object v0, p0, ${spinLoadCollectorClass.type}->${spinVmField.name}:$SPIN_WHEEL_VIEW_MODEL
                invoke-static {v0}, $AUTO_CLAIM->onSpinWheelLoaded(Ljava/lang/Object;)V
            """.trimIndent(),
        )

        val spinResponseHandler = spinWheelResponseHandlerFingerprint.method
        val spinRespReturnIdx = spinResponseHandler.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        spinResponseHandler.addInstructions(
            spinRespReturnIdx,
            "invoke-static {p0}, $AUTO_CLAIM->onSpinResponseHandled(Ljava/lang/Object;)V",
        )

        // Keep references to the resolved methods so your extension runtime can invoke them via
        // reflection or direct bridge methods.
        val _ = fetchRewardsListMethod
        val _ = claimRewardsMethod
        val _ = spinWheelClaimBuilderFingerprint.method
    }
}
