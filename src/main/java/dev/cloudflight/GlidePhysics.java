package dev.cloudflight;

/** One vanilla elytra tick, shared by landing prediction and offline braking comparisons. */
public final class GlidePhysics {
    public static void step(double[] velocity,double yaw,double pitch){
        double vx=velocity[0],vy=velocity[1],vz=velocity[2];
        double p=-Math.toRadians(pitch),c=Math.cos(p),s=Math.sin(p),c2=c*c;
        double hx=-Math.sin(Math.toRadians(yaw)),hz=Math.cos(Math.toRadians(yaw));
        double h=Math.hypot(vx,vz);vy+=.08*(-1+c2*.75);
        if(vy<0&&c>0){double lift=-vy*.1*c2;vx+=hx*lift;vy+=lift;vz+=hz*lift;}
        if(p>0&&c>0){double lift=h*s*.04;vx-=hx*lift;vy+=lift*3.2;vz-=hz*lift;}
        if(c>0){vx+=(hx*h-vx)*.1;vz+=(hz*h-vz)*.1;}
        velocity[0]=vx*.99;velocity[1]=vy*.98;velocity[2]=vz*.99;
    }
}
