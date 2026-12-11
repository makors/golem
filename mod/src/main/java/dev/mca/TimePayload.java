package dev.mca;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Client -> server: the agent's client asks the server to freeze, unfreeze or step the world.
 * The server only accepts it from the agent's own player (MCA_BOT_NAME), so the agent needs no op rights.
 */
public record TimePayload(int action, int ticks) implements CustomPacketPayload {
    public static final int UNFREEZE = 0, FREEZE = 1, STEP = 2;
    public static final Type<TimePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("minecraft-agent", "time"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TimePayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, TimePayload::action, ByteBufCodecs.VAR_INT, TimePayload::ticks, TimePayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
