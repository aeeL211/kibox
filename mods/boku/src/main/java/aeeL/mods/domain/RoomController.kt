package aeeL.mods.domain

/**
 * Room actions and the state the menu shows for them. The UI reads
 * [selected], [followingKey], and [aura], and calls the actions; every queue
 * request goes through [gateway], so the state only changes when native
 * accepts the request.
 */
class RoomController(private val gateway: MenuGateway) {

    enum class Aura(val heavy: Boolean) {
        LIGHT(false),
        HEAVY(true)
    }

    var selected: Player? = null
        private set

    var followingKey: String? = null
        private set

    var auraTargetKey: String? = null
        private set

    var aura: Aura? = null
        private set

    /** Picks [player], or releases it when it is already selected. */
    fun select(player: Player) {
        if (selected?.key == player.key) {
            deselect()
        } else {
            selected = player
        }
    }

    fun deselect() {
        val player = selected ?: return
        if (followingKey == player.key) {
            gateway.stopFollowPlayer()
            followingKey = null
        }
        if (auraTargetKey == player.key) {
            clearAura()
        }
        selected = null
    }

    /**
     * Refreshes local state after the player list changed: the selected name
     * follows the room, and a target that left releases its follow or aura.
     */
    fun sync(players: List<Player>) {
        val keys = players.mapTo(HashSet()) { it.key }
        val current = selected
        if (current != null) {
            selected = players.firstOrNull { it.key == current.key }
        }
        if (followingKey != null && followingKey !in keys) {
            followingKey = null
        }
        if (auraTargetKey != null && auraTargetKey !in keys) {
            auraTargetKey = null
            aura = null
        }
    }

    fun isFollowingSelected(): Boolean = selected != null && followingKey == selected?.key

    fun isAuraOnSelected(): Boolean = selected != null && auraTargetKey == selected?.key

    fun visit(): Boolean {
        val player = selected ?: return false
        return gateway.visitPlayer(player.key, player.name)
    }

    fun toggleFollow(): Boolean {
        val player = selected ?: return false
        if (followingKey == player.key) {
            if (!gateway.stopFollowPlayer()) {
                return false
            }
            followingKey = null
            return true
        }
        if (!gateway.followPlayer(player.key, player.name)) {
            return false
        }
        followingKey = player.key
        return true
    }

    /** The key and name are passed in because a confirmed double tap may outlive the selection. */
    fun startAura(key: String, name: String, heavy: Boolean): Boolean {
        if (!gateway.explosionAura(key, name, heavy)) {
            return false
        }
        auraTargetKey = key
        aura = if (heavy) Aura.HEAVY else Aura.LIGHT
        return true
    }

    fun stopAura(): Boolean {
        if (!gateway.stopExplosionAura()) {
            return false
        }
        auraTargetKey = null
        aura = null
        return true
    }

    /** Stops the aura locally; the game thread also stops it when the target leaves. */
    fun clearAura() {
        if (auraTargetKey == null) {
            return
        }
        auraTargetKey = null
        aura = null
        gateway.stopExplosionAura()
    }

    fun kick(player: Player, permanent: Boolean): Boolean =
        gateway.kickPlayer(player.key, player.name, permanent)

    fun copySkin(player: Player): Boolean = gateway.copyPlayerSkin(player.key, player.name)

    fun copyAvatar(player: Player): Boolean = gateway.copyPlayerAvatar(player.key, player.name)

    fun takeover(name: String): Boolean = gateway.takeoverHost(name)

    fun disband(): Boolean = gateway.disbandRoom()
}
