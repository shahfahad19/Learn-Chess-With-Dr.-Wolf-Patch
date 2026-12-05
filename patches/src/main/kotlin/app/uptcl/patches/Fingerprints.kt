package patches.uptcl

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val USER_ACTIVITY =
    "Lwork/space/superapp/presentation/activities/UserActivity;"
internal const val DAILY_REWARDS_VIEW_MODEL =
    "Lwork/space/superapp/presentation/viewModels/rewards/DailyRewardsViewModel;"
internal const val SPIN_WHEEL_VIEW_MODEL =
    "Lwork/space/superapp/presentation/activities/user/rewards/spin_wheel/SpinWheelViewModel;"
internal const val SPIN_WHEEL_USE_CASE =
    "Lwork/space/superapp/domain/usecases/spin_wheel/SpinWheelUseCase;"
internal const val SPIN_WHEEL_CHILD_RESPONSE =
    "Lwork/space/superapp/data/remote/dto/spin_wheel/SpinWheelChildResponse;"
internal const val CLAIM_REWARD_REQUEST_MODEL =
    "Lwork/space/superapp/domain/models/daily_rewards/request/ClaimRewardRequestModel;"
internal const val REWARD_HISTORY_REQUEST_MODEL =
    "Lwork/space/superapp/domain/models/daily_rewards/request/RewardHistoryRequestModel;"
internal const val DAILY_REWARD_USE_CASE_IMPL =
    "Lo/LazyGridDslKtitems8;"
internal const val CONTINUATION =
    "Lkotlin/coroutines/Continuation;"

internal val userActivityOnCreateFingerprint = Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    custom = { method, classDef ->
        classDef.type == USER_ACTIVITY && method.name == "onCreate"
    },
)

/**
 * DailyRewardsViewModel.callClaimRewardsAPI$1.invokeSuspend — builds [CLAIM_REWARD_REQUEST_MODEL]
 * and invokes the daily reward claim flow.
 */
internal val dailyRewardsClaimCoroutineFingerprint = Fingerprint(
    returnType = "Ljava/lang/Object;",
    accessFlags = listOf(AccessFlags.FINAL),
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(definingClass = CLAIM_REWARD_REQUEST_MODEL, name = "<init>"),
    ),
    custom = { _, classDef ->
        classDef.type.startsWith("$DAILY_REWARDS_VIEW_MODEL\$")
    },
)

/**
 * DailyRewardsViewModel.callGetRewardsListAPI$1.invokeSuspend — fetches the 7-day rewards list
 * via the single-param Continuation call on [DAILY_REWARD_USE_CASE_IMPL].
 */
internal val dailyRewardsListCoroutineFingerprint = Fingerprint(
    returnType = "Ljava/lang/Object;",
    custom = { method, classDef ->
        val insns = method.implementation?.instructions
        if (!classDef.type.startsWith("$DAILY_REWARDS_VIEW_MODEL\$") || method.name != "invokeSuspend" || insns == null) {
            false
        } else {
            val hasListUseCaseCall = insns.any { insn ->
                val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass == DAILY_REWARD_USE_CASE_IMPL &&
                    ref.parameterTypes.map { it.toString() } == listOf(CONTINUATION)
            }
            val hasOtherRewardRefs = insns.any { insn ->
                val ref = (insn as? ReferenceInstruction)?.reference
                (ref is TypeReference && ref.type == CLAIM_REWARD_REQUEST_MODEL) ||
                    (ref is MethodReference &&
                        ref.parameterTypes.map { it.toString() } ==
                            listOf(REWARD_HISTORY_REQUEST_MODEL, CONTINUATION))
            }
            hasListUseCaseCall && !hasOtherRewardRefs
        }
    },
)

/**
 * SpinWheelViewModel.getSpinWheel$1.invokeSuspend — loads wheel configuration & ad metadata.
 */
internal val spinWheelLoadCoroutineFingerprint = Fingerprint(
    returnType = "Ljava/lang/Object;",
    accessFlags = listOf(AccessFlags.FINAL),
    parameters = listOf("Ljava/lang/Object;"),
    custom = { method, classDef ->
        classDef.type.startsWith("$SPIN_WHEEL_VIEW_MODEL\$") &&
            method.name == "invokeSuspend" &&
            method.implementation?.instructions?.any { insn ->
                val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass == SPIN_WHEEL_USE_CASE &&
                    ref.parameterTypes.map { it.toString() } == listOf(CONTINUATION)
            } == true
    },
)

/**
 * SpinWheelViewModel's claim-request builder — constructs [CLAIM_REWARD_REQUEST_MODEL] and logs
 * `"spinTheWheel_clam"`.
 */
internal val spinWheelClaimBuilderFingerprint = Fingerprint(
    returnType = CLAIM_REWARD_REQUEST_MODEL,
    filters = listOf(
        string("spinTheWheel_clam"),
        methodCall(definingClass = CLAIM_REWARD_REQUEST_MODEL, name = "<init>"),
    ),
    custom = { _, classDef ->
        classDef.type == SPIN_WHEEL_VIEW_MODEL
    },
)

/**
 * SpinWheelViewModel's response processor — logs `"Spin the wheel"` and checks `"Reward Claimed"`.
 */
internal val spinWheelResponseHandlerFingerprint = Fingerprint(
    returnType = "V",
    filters = listOf(
        string("Reward Claimed"),
        string("Spin the wheel"),
    ),
    custom = { _, classDef ->
        classDef.type == SPIN_WHEEL_VIEW_MODEL
    },
)
