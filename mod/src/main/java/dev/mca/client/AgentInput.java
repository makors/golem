package dev.mca.client;

import net.minecraft.client.player.ClientInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/** The agent's keyboard: replaces KeyboardInput on the local player, so movement is real client input. */
public final class AgentInput extends ClientInput {
    public float forward, strafe; // -1..1; strafe +1 is left, like the A key
    public boolean jumpHeld, jumpOnce, sneak, sprint;

    public void reset() {
        forward = strafe = 0;
        jumpHeld = jumpOnce = sneak = sprint = false;
    }

    @Override
    public void tick() {
        boolean jump = jumpHeld || jumpOnce;
        jumpOnce = false;
        keyPresses = new Input(forward > 0.1f, forward < -0.1f, strafe > 0.1f, strafe < -0.1f, jump, sneak, sprint);
        Vec2 v = new Vec2(strafe, forward);
        float len = v.length();
        moveVector = len > 1 ? v.scale(1 / len) : v;
    }
}
