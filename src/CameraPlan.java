package otw.music;

import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Shot planning in player-relative coordinates. A cut never flies between two unrelated shots. */
final class CameraPlan {
    enum Move { PAN, ORBIT, IN, OUT, LOW, RISE, SHOULDER, HOLD }
    enum Part { INTRO, VERSE, BUILD, CHORUS, BREAK, BRIDGE, END }

    static Part section(Track track,long ms) {
        if (track.durationMs>0 && ms>=track.durationMs-9000) return Part.END;
        int i=track.index(ms);
        if (ms<6000) return Part.INTRO;
        if (i<0 || !track.synced || Track.rest(track.lines.get(i))) return Part.BREAK;
        if (track.chorus(i)) return Part.CHORUS;
        if (track.chorus(i+1) || track.chorus(i+2)) return Part.BUILD;
        if (track.durationMs>0 && ms>track.durationMs*.6 && ms<track.durationMs*.82) return Part.BRIDGE;
        return Part.VERSE;
    }

    static int seconds(Style s,Part part,int shot) {
        if (s.shotSeconds!=0) return s.shotSeconds;
        if (s.cameraStyle==Style.Direction.RELAXED) return 15;
        if (s.cameraStyle==Style.Direction.DYNAMIC) return 8+shot%3;
        return switch (part) {
            case CHORUS,BUILD -> 8;
            case INTRO,END,BREAK -> 13;
            default -> 10+shot%3;
        };
    }

    enum View { PLAYER, SPAN, OVERLOOK, LANDMARK, PANORAMA, SKY }

    record Rail(Move move,double angle,double radius,double height,double travel,int side,boolean portrait,View view) {
        Rail(Move move,double angle,double radius,double height,double travel,int side,boolean portrait) {
            this(move,angle,radius,height,travel,side,portrait,View.PLAYER);
        }
        boolean outward() { return view!=View.PLAYER && view!=View.SKY; }
        private static final double BRIDGE_TRAVEL=2.8;
        Vec3 at(double t) {
            t=Math.clamp(t,0,1);
            double u=t*t*t*(10+t*(-15+6*t)), a=angle, r=radius, h=height;
            switch (move) {
                case PAN,LOW -> a+=travel*(u-.5)*.22;
                case ORBIT -> a+=travel*(u-.5)*.46;
                case IN -> r*=1-Math.abs(travel)*.13*u;
                case OUT -> {
                    if (view==View.SPAN) r+=Math.abs(travel)*BRIDGE_TRAVEL*u;
                    else r*=1-Math.abs(travel)*.13*(1-u);
                }
                case RISE -> h+=Math.abs(travel)*Math.min(1.2,r*.18)*u;
                case SHOULDER -> a+=travel*.18*(u-.5);
                case HOLD -> {}
            }
            return new Vec3(-Math.sin(a)*r,h,Math.cos(a)*r);
        }
        boolean safe(Predicate<Vec3> clear) {
            // Check the whole eased curve, including the outside of a turn.
            double len=switch(move) {
                case ORBIT -> .46*radius;
                case PAN,LOW -> .22*radius;
                case RISE -> Math.min(1.2,radius*.18);
                case IN,OUT -> view==View.SPAN ? BRIDGE_TRAVEL : .13*radius;
                case SHOULDER -> .18*radius;
                case HOLD -> 0;
            };
            int n=Math.max(1,(int)Math.ceil(len*Math.abs(travel)*1.875/.32));
            for (int i=0;i<=n;i++) if (!clear.test(at(i/(double)n))) return false;
            return true;
        }
    }

    /** Vertical FOV in degrees, physical render aspect and the player's actual height. */
    record Lens(double fov,double aspect,double height,boolean adaptive) {
        boolean split() { return adaptive && aspect>1.22; }
        double degrees(boolean portrait) {
            return portrait ? 70 : Math.clamp(fov,48,80);
        }
        double tangent(boolean portrait) { return Math.tan(Math.toRadians(degrees(portrait))*.5); }
        double shift(boolean portrait) {
            return split() ? Math.atan(Math.min(.68,(portrait?.36:.33)*aspect*tangent(portrait))) : 0;
        }
        Frame frame(Rail rail,double t) {
            Vec3 v=rail.at(t);
            if (rail.view==View.SKY) {
                double tilt=.145+.075*t*t*(3-2*t);
                double pitch=-Math.toRadians(degrees(false))*tilt;
                double yaw=Math.atan2(v.x,-v.z);
                double d=Math.hypot(v.x,v.z), tan=tangent(false);
                return new Frame(v,yaw,pitch,project(d,v.y-.41*height,pitch,tan),
                        project(d,v.y-.12*height,pitch,tan),project(d,v.y+.59*height,pitch,tan));
            }
            if (rail.outward()) return landscape(rail,v,t);
            double angle=shift(rail.portrait)*rail.side;
            double d=Math.hypot(v.x,v.z)*Math.cos(angle);
            double aim=rail.portrait?.75:split()?.51:.36;
            // Include the near corner of the head and outer skin layer in the top margin.
            double near=d-height*.21;
            double ceiling=Math.atan2(v.y-height*.46,near)+Math.atan(.78*tangent(rail.portrait));
            double pitch=Math.min(ceiling,Math.atan2(v.y-(aim-.59)*height,d));
            double yaw=Math.atan2(v.x,-v.z)+angle;
            double tan=tangent(rail.portrait);
            double top=project(d,v.y-.41*height,pitch,tan);
            double shoulder=project(d,v.y-.12*height,pitch,tan);
            double foot=project(d,v.y+.59*height,pitch,tan);
            return new Frame(v,yaw,pitch,top,shoulder,foot);
        }
        private Frame landscape(Rail rail,Vec3 offset,double t) {
            // Frame the feature opposite the lyrics. A bridge keeps its vanishing point steady.
            double drift=(t*t*(3-2*t)-.5)*rail.travel;
            double pan=rail.view==View.SPAN ? 0 : drift*.21;
            double yaw=rail.angle+shift(false)*rail.side*.92+pan;
            double pitch=switch (rail.view) {
                case OVERLOOK -> 15+drift*7;
                case SPAN -> 10;
                case LANDMARK -> -10+drift*5;
                default -> 5;
            };
            return new Frame(offset,yaw,Math.toRadians(pitch),0,0,0);
        }
        private static double project(double depth,double delta,double pitch,double tan) {
            double z=depth*Math.cos(pitch)+delta*Math.sin(pitch);
            if (z<=.05) return Double.NaN;
            return .5-(depth*Math.sin(pitch)-delta*Math.cos(pitch))/(2*tan*z);
        }
    }
    /** The plane stays in the world as the camera tilts up from behind the player. */
    record Sky(Vec3 center,double yaw,double elevation,double height,double aspect) {
        Vec3 point(double x,double y) {
            double vertical=y*height, horizontal=x*height;
            double away=-vertical*Math.sin(elevation);
            return center.add(-Math.cos(yaw)*horizontal-Math.sin(yaw)*away,vertical*Math.cos(elevation),
                    -Math.sin(yaw)*horizontal+Math.cos(yaw)*away);
        }
    }
    static Rail skyRail(Lens lens,double heading,Style style,int sequence,double distanceFactor) {
        double distance=distanceFactor*lens.height/(.58*lens.tangent(false));
        double angle=heading+Math.PI+switch (sequence%3) { case 1 -> .38; case 2 -> -.38; default -> 0; };
        return new Rail(Move.PAN,angle,distance,-lens.height*.21,travel(style,sequence)*.7,0,false,View.SKY);
    }
    static Sky sky(Lens lens,Rail path,int depth,Vec3 pivot) {
        double distance=16+depth*.16;
        double yaw=path.angle-Math.PI;
        double elevation=Math.toRadians(lens.degrees(false)*.41);
        double forward=distance*Math.cos(elevation);
        Vec3 center=pivot.add(path.at(.5)).add(-Math.sin(yaw)*forward,distance*Math.sin(elevation),Math.cos(yaw)*forward);
        return new Sky(center,yaw,elevation,2*distance*lens.tangent(false),lens.aspect);
    }
    record Frame(Vec3 offset,double yaw,double pitch,double top,double shoulder,double foot) {
        double size() { return foot-top; }
        boolean fits(boolean portrait) {
            return top>.085 && top<.49 && shoulder>top &&
                    (portrait ? shoulder<.82 && foot>1 : shoulder<.64 && foot<.925 && size()>.085);
        }
    }

    static Rail candidate(int i,int shot,double heading,Part part,Style s,Lens lens) {
        int ring=i%6, spoke=i/6;
        boolean portrait=ring==5;
        double fraction=switch(ring) { case 0->.51; case 1->.68; case 2->.30; case 3->.42; case 4->.17; default->1.18; };
        double radius=portrait ? (spoke%2==0 ? 1.14 : 1.35) : Math.clamp(lens.height/(2*lens.tangent(false)*fraction*Math.cos(lens.shift(false))),1.45,11.5);
        double a=heading+Math.PI+spoke*Math.PI/4;
        int pick=Math.floorMod(spoke+shot+ring,4);
        Move move=switch(part) {
            case INTRO,BREAK -> pick<3 ? Move.OUT : Move.RISE;
            case BUILD -> Move.IN;
            case CHORUS -> pick==0 ? Move.LOW : pick==1 ? Move.RISE : Move.ORBIT;
            case END -> Move.OUT;
            case BRIDGE -> pick<2 ? Move.HOLD : Move.IN;
            case VERSE -> switch(pick) { case 0 -> Move.SHOULDER; case 1 -> Move.IN; case 2 -> Move.PAN; default -> Move.ORBIT; };
        };
        if (portrait) move=Move.HOLD;
        if (ring==1 && (move==Move.IN || move==Move.OUT || move==Move.RISE)) move=Move.PAN;
        if (s.cameraStyle==Style.Direction.RELAXED && (move==Move.ORBIT || move==Move.RISE)) move=Move.PAN;
        double h=portrait ? .50 : move==Move.LOW ? -.38 : move==Move.RISE ? .32 : radius>5 ? .68 : .22;
        return new Rail(move,a,radius,h,travel(s,shot),shot%2==0?1:-1,portrait);
    }

    static double travel(Style s,int shot) {
        double amount=s.cameraSpeed.factor*(s.cameraStyle==Style.Direction.DYNAMIC?1.07:s.cameraStyle==Style.Direction.RELAXED?.65:1);
        return shot%2==0?amount:-amount;
    }

    static double score(Rail r,Part part,double heading,Rail[] history,double space,double light,Lens lens,int shot) {
        Frame frame=lens.frame(r,.5);
        if (!frame.fits(r.portrait) || !lens.frame(r,0).fits(r.portrait) || !lens.frame(r,1).fits(r.portrait))
            return Double.NEGATIVE_INFINITY;
        double target=switch(part) {
            case INTRO,END -> .18;
            case BREAK -> shot%2==0?.30:.18;
            case CHORUS -> shot%2==0?.32:.53;
            case BUILD -> .53;
            case BRIDGE -> .70;
            case VERSE -> shot%3==0?.52:shot%3==1?.70:.31;
        };
        double facing=Math.cos(r.angle-heading);
        // Prefer a three-quarter view. Reserve a close-up for a face, never the back of a head.
        if (r.portrait && (facing<.5 || !lens.split() && lens.aspect()<1)) return Double.NEGATIVE_INFINITY;
        double composition=-Math.abs(facing-.71)*1.35-Math.abs(Math.log(frame.size()/target))*4;
        if (r.portrait) composition-=1;
        // Give the subject looking room toward the lyric side of the frame.
        if (lens.split() && Math.sin(r.angle-heading)*r.side<-.1) composition-=.7;
        if (part==Part.BREAK && r.move==Move.OUT) composition+=.5;
        for (int i=0;i<history.length;i++) {
            Rail prior=history[i];
            if (prior==null || prior.outward()) continue;
            double similar=Math.cos(prior.angle-r.angle);
            if (similar>.95) composition-=5./(i+1);
            else if (similar>.6) composition-=1.25/(i+1);
            if (i==0 && prior.move==r.move) composition-=.85;
            if (Math.abs(Math.log(prior.radius/r.radius))<.24) composition-=1.3/(i+1);
        }
        return space*4+light*.55+composition;
    }
}
