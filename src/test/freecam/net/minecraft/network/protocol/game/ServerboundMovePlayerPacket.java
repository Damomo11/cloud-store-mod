package net.minecraft.network.protocol.game;
import net.minecraft.network.protocol.Packet;
public class ServerboundMovePlayerPacket {public record Rot(float yaw,float pitch,boolean onGround,boolean horizontalCollision) implements Packet<Object> {}}
