package net.minecraft.world.entity;
import net.minecraft.world.phys.Vec3;
public class Entity {
 public double xo,yo,zo;public float yRotO,xRotO;public boolean noPhysics,horizontalCollision,alive=true;private Vec3 pos=Vec3.ZERO;private float yaw,pitch;
 public void setPos(double x,double y,double z){pos=new Vec3(x,y,z);}public void setPos(Vec3 p){pos=p;}public Vec3 position(){return pos;}public double getX(){return pos.x;}public double getY(){return pos.y;}public double getZ(){return pos.z;}
 public float getYRot(){return yaw;}public float getXRot(){return pitch;}public void setYRot(float v){yaw=v;}public void setXRot(float v){pitch=v;}public void setNoGravity(boolean v){}public float getEyeHeight(){return 1.62f;}
 public Vec3 getEyePosition(){return pos.add(0,getEyeHeight(),0);}public Vec3 getEyePosition(float partial){return getEyePosition();}
 public Vec3 getViewVector(float partial){double y=Math.toRadians(yaw),p=Math.toRadians(pitch);return new Vec3(-Math.sin(y)*Math.cos(p),-Math.sin(p),Math.cos(y)*Math.cos(p));}
 public void turn(double x,double y){yaw+=x*.15;pitch+=y*.15;}public boolean isAlive(){return alive;}
}
