package com.tracel.platform.game.blame

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.causeBy
import com.tracel.platform.common.capture.blame.causeOr
import java.util.*

/**
 * Why a block changed. Changes that belong to one moment share its [millis].
 */
public data class Reason(
    val action: ActionKind,
    val cause: CauseKind,
    val by: HolderId? = null,
    val millis: Long? = null,
) {
    companion {
        public fun byPlayer(player: UUID, action: ActionKind = ActionKind.BLOCK_CHANGE): Reason =
            Reason(action, CauseKind.PLAYER_ACTION, HolderId.Player(player))

        /**
         * The doing of [player] if there is one, [otherwise] if not.
         */
        public fun of(action: ActionKind, player: UUID?, otherwise: CauseKind = CauseKind.NATURAL): Reason =
            Reason(action, causeOr(player, otherwise), player?.let(HolderId::Player))

        /**
         * The doing of [who], or of the world if it is nobody's.
         */
        public fun of(action: ActionKind, who: HolderId?): Reason = Reason(action, causeBy(who), who)
    }
}
