#!/usr/bin/env python3
"""ASTRA free procedural 3D storyboard renderer. Requires Blender 3.6+ and FFmpeg.
This creates stylised procedural characters/scenes; it is not a text-to-3D neural model.
"""
import argparse, hashlib, math, os, random, re, subprocess, sys, wave, struct
from pathlib import Path

def get_args():
    av=sys.argv[sys.argv.index("--")+1:] if "--" in sys.argv else sys.argv[1:]
    p=argparse.ArgumentParser()
    p.add_argument("--story",required=True); p.add_argument("--audio",default="")
    p.add_argument("--out",required=True); p.add_argument("--width",type=int,default=1280)
    p.add_argument("--height",type=int,default=720); p.add_argument("--fps",type=int,default=24)
    return p.parse_args(av)

def norm(s): return re.sub(r"\s+"," ",s or "").strip()

def parse_scenes(text):
    parts=re.split(r"(?im)(?=^SCENE\s+\d+\b)",text); scenes=[]
    for part in parts:
        m=re.search(r"(?im)^SCENE\s+(\d+)\s*[—:-]?\s*(.*)$",part)
        if not m: continue
        def f(label,default=""):
            q=re.search(r"(?ims)^\s*"+re.escape(label)+r"\s*:\s*(.*?)(?=^\s*[A-Z][A-Za-z /()_-]{2,}\s*:|\Z)",part)
            return norm(q.group(1)) if q else default
        d=re.search(r"(?im)^Duration\s*:\s*(\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m)?",part)
        sec=float(d.group(1)) if d else 6
        if d and (d.group(2) or "").lower().startswith("m"): sec*=60
        scenes.append(dict(title=norm(m.group(2)) or "Scene",duration=max(2,min(sec,90)),
          location=f("Location and environment","Fantasy landscape"),lighting=f("Time, weather and lighting","Cinematic golden-hour light"),
          characters=f("Characters visible","ASTRA Hero"),action=f("Visual action","The hero walks forward and looks around"),
          props=f("Background and props",""),camera=f("Camera shot and movement","Slow cinematic push-in"),
          animation=f("Animation instructions","Walk cycle with expressive arm gestures"),
          sfx=f("Sound effects",""),music=f("Background music","Adventure ambience")))
    if not scenes:
        scenes=[dict(title="The Beginning",duration=8,location="Fantasy valley",lighting="Dawn",characters="ASTRA Hero",action=text[:350],props="",camera="Slow push-in",animation="Walk forward",sfx="",music="Ambient")]
    return scenes[:30]

def character_names(text,scenes):
    sec=re.search(r"(?is)CHARACTER BIBLE(.*?)(?:VISUAL STYLE GUIDE|SCENE-BY-SCENE STORYBOARD)",text)
    block=sec.group(1) if sec else ""
    found=[]
    for pat in (r"(?im)^\s*(?:[-*•]\s*)?\**(?:Name|Character)\**\s*[:—-]\s*([^\n,;]+)",
                r"(?im)^\s*[-*•]\s*([A-Z][A-Za-z]+(?:\s+[A-Z][A-Za-z]+){0,3})\s*[—:]"):
        for m in re.finditer(pat,block):
            n=norm(m.group(1)).strip(" -*")
            if n and n.lower() not in [x.lower() for x in found]: found.append(n)
    if not found:
        for s in scenes:
            for n in re.split(r",| and |&",s["characters"]):
                n=norm(n)
                if n and len(n)<36 and n.lower() not in ("hero","main character","protagonist") and n.lower() not in [x.lower() for x in found]: found.append(n)
    return found[:6] or ["ASTRA Hero"]

def color_for(name):
    h=int(hashlib.md5(name.encode()).hexdigest()[:6],16)
    return (.12+((h>>16)&255)/420,.12+((h>>8)&255)/420,.18+(h&255)/420)

def write_sound_bed(scenes,duration,path):
    rate=22050; count=max(1,int(duration*rate)); rng=random.Random(77)
    samples=[0.0]*count
    chord=(110.0,164.81,220.0)
    for i in range(count):
        t=i/rate
        samples[i]=sum(math.sin(2*math.pi*f*t+.15*math.sin(t*.3)) for f in chord)/3*.035
    span=duration/max(1,len(scenes))
    for ix,s in enumerate(scenes):
        cue=(s["sfx"]+" "+s["action"]).lower()
        start=int((ix*span+.2)*rate); length=min(int(.42*rate),count-start)
        if length<=0: continue
        impact=any(k in cue for k in ("impact","crash","fight","explosion"," удар"))
        watery=any(k in cue for k in ("water","rain","ocean","river"))
        windy=any(k in cue for k in ("wind","storm","whoosh","flight"))
        if impact or watery or windy:
            for j in range(length):
                env=(1-j/length)**2
                noise=(rng.random()*2-1) if watery or windy else math.sin(2*math.pi*(70+ix*11)*j/rate)
                samples[start+j]+=noise*env*(.13 if impact else .055)
    with wave.open(path,"wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate)
        w.writeframes(b"".join(struct.pack("<h",int(max(-1,min(1,x))*32767)) for x in samples))

def render_in_blender(story,audio,out,width,height,fps):
    import bpy
    from mathutils import Vector
    scenes=parse_scenes(story); names=character_names(story,scenes)
    bpy.ops.object.select_all(action="SELECT"); bpy.ops.object.delete(use_global=False)
    sc=bpy.context.scene
    engines=bpy.types.RenderSettings.bl_rna.properties["engine"].enum_items.keys()
    sc.render.engine="BLENDER_EEVEE_NEXT" if "BLENDER_EEVEE_NEXT" in engines else "BLENDER_EEVEE"
    sc.render.resolution_x=width; sc.render.resolution_y=height; sc.render.resolution_percentage=100
    sc.render.fps=fps; sc.render.image_settings.file_format="FFMPEG"; sc.render.ffmpeg.format="MPEG4"; sc.render.ffmpeg.codec="H264"; sc.render.ffmpeg.constant_rate_factor="MEDIUM"
    sc.world.color=(.025,.035,.07)
    def mat(n,c,metal=0):
        m=bpy.data.materials.new(n); m.diffuse_color=(*c,1); m.metallic=metal; m.roughness=.4; return m
    skin=mat("Warm skin",(.72,.43,.28)); dark=mat("Hair and details",(.025,.03,.05)); white=mat("Eye white",(.95,.95,.9)); gold=mat("Gold",(.9,.56,.1),.55)
    def sphere(n,loc,scale,ma):
        bpy.ops.mesh.primitive_uv_sphere_add(segments=20,ring_count=12,location=loc); o=bpy.context.object; o.name=n; o.scale=scale; o.data.materials.append(ma); bpy.ops.object.shade_smooth(); return o
    def rod(n,a,b,r,ma):
        mid=(Vector(a)+Vector(b))/2; v=Vector(b)-Vector(a)
        bpy.ops.mesh.primitive_cylinder_add(vertices=14,radius=r,depth=v.length,location=mid); o=bpy.context.object; o.name=n; o.data.materials.append(ma); o.rotation_mode="QUATERNION"; o.rotation_quaternion=v.to_track_quat("Z","Y"); return o
    def make_character(name,x):
        root=bpy.data.objects.new("CHAR_"+name,None); sc.collection.objects.link(root); root.location=(0,0,0)
        costume=mat("Costume "+name,color_for(name),.12)
        torso=sphere(name+" torso",(x,0,1.35),(.43,.28,.62),costume)
        head=sphere(name+" head",(x,0,2.18),(.34,.31,.4),skin)
        hair=sphere(name+" hair",(x,.02,2.43),(.35,.32,.2),dark)
        eyeL=sphere(name+" eye L",(x-.12,-.285,2.22),(.045,.025,.055),white)
        eyeR=sphere(name+" eye R",(x+.12,-.285,2.22),(.045,.025,.055),white)
        pupilL=sphere(name+" pupil L",(x-.12,-.308,2.22),(.018,.012,.027),dark)
        pupilR=sphere(name+" pupil R",(x+.12,-.308,2.22),(.018,.012,.027),dark)
        mouth=sphere(name+" mouth",(x,-.306,2.035),(.085,.018,.025),dark)
        # Distinct costume accent and articulated arm/leg segments.
        belt=rod(name+" belt",(x-.32,0,.94),(x+.32,0,.94),.045,gold)
        parts=[torso,head,hair,eyeL,eyeR,pupilL,pupilR,mouth,belt]
        pivots=[]
        for side in (-1,1):
            shoulder=bpy.data.objects.new(name+" arm pivot",None); sc.collection.objects.link(shoulder); shoulder.location=(x+side*.37,0,1.72); shoulder.parent=root
            arm=rod(name+" upper arm",(0,0,0),(side*.31,0,-.48),.105,skin); arm.parent=shoulder; arm.location=(side*.155,0,-.24); pivots.append(shoulder); parts.append(arm)
            hip=bpy.data.objects.new(name+" leg pivot",None); sc.collection.objects.link(hip); hip.location=(x+side*.18,0,.82); hip.parent=root
            leg=rod(name+" leg",(0,0,0),(0,0,-.68),.13,costume); leg.parent=hip; leg.location=(0,0,-.34); pivots.append(hip); parts.append(leg)
            boot=sphere(name+" boot",(x+side*.18,-.05,.08),(.17,.27,.1),dark); parts.append(boot)
        for ob in parts:
            if ob.parent is None: ob.parent=root
        return root,pivots,mouth
    # Ground, distant scenery, camera and key/fill lighting.
    ground=mat("Environment ground",(.045,.085,.12))
    bpy.ops.mesh.primitive_plane_add(size=180,location=(0,0,-.06)); bpy.context.object.data.materials.append(ground)
    bpy.ops.object.camera_add(location=(0,-10,3.6)); cam=bpy.context.object; sc.camera=cam; cam.data.lens=48
    cam.rotation_euler=(Vector((0,0,1.3))-cam.location).to_track_quat("-Z","Y").to_euler()
    bpy.ops.object.light_add(type="AREA",location=(-3,-4,7)); key=bpy.context.object; key.data.energy=1350; key.data.shape="DISK"; key.data.size=6
    bpy.ops.object.light_add(type="AREA",location=(4,2,4)); fill=bpy.context.object; fill.data.energy=850; fill.data.color=(.3,.55,1); fill.data.size=5
    chars={n:make_character(n,(i-(min(len(names),4)-1)/2)*1.25) for i,n in enumerate(names[:4])}
    def title_obj(body,z,size,ma):
        cu=bpy.data.curves.new("Caption","FONT"); cu.body=body[:110]; cu.size=size; cu.extrude=.001
        ob=bpy.data.objects.new("Caption",cu); sc.collection.objects.link(ob); ob.location=(-4.4,-.15,z); ob.rotation_euler=(math.radians(90),0,0); cu.materials.append(ma); return ob
    def env_for(s,idx):
        loc=s["location"].lower()
        palette=(.06,.12,.18)
        if any(k in loc for k in ("forest","jungle","wood")): palette=(.025,.12,.055)
        elif any(k in loc for k in ("desert","sand")): palette=(.24,.13,.045)
        elif any(k in loc for k in ("ocean","sea","beach","river")): palette=(.025,.12,.22)
        elif any(k in loc for k in ("castle","kingdom","palace","city")): palette=(.13,.09,.18)
        sc.world.color=palette
        # Scene-specific landmark silhouettes: trees, towers, dunes or rock spires.
        for j in range(7):
            xx=(j-3)*2.5
            if any(k in loc for k in ("forest","jungle","wood")):
                bpy.ops.mesh.primitive_cone_add(vertices=7,radius1=.8,radius2=.05,depth=3,location=(xx,4,1.45))
                ob=bpy.context.object; ob.data.materials.append(mat("Tree green "+str(idx)+str(j),(.035,.18+.015*j,.07)))
            elif any(k in loc for k in ("castle","kingdom","palace","city")):
                bpy.ops.mesh.primitive_cube_add(size=1,location=(xx,4,1.0)); ob=bpy.context.object; ob.scale=(.7,.65,1.8+(j%3)*.5); ob.data.materials.append(mat("Stone "+str(idx)+str(j),(.22,.2,.24)))
            else:
                bpy.ops.mesh.primitive_cone_add(vertices=6,radius1=1.4,radius2=.0,depth=2.5+(j%3),location=(xx,4,1.1))
                ob=bpy.context.object; ob.data.materials.append(mat("Landmark "+str(idx)+str(j),(.1,.13,.19)))
            ob.name="Scene "+str(idx+1)+" scenery"
            ob.hide_render=True; ob.keyframe_insert(data_path="hide_render",frame=1)
            ob.hide_render=False; ob.keyframe_insert(data_path="hide_render",frame=scene_start)
            ob.hide_render=True; ob.keyframe_insert(data_path="hide_render",frame=scene_end+1)
    total_duration=sum(s["duration"] for s in scenes)
    if audio and os.path.isfile(audio):
        try:
            sec=float(subprocess.check_output(["ffprobe","-v","error","-show_entries","format=duration","-of","default=nw=1:nk=1",audio],text=True).strip())
            total_duration=max(2,sec)
        except Exception: pass
    total_frames=max(fps*2,int(total_duration*fps))
    # Approximate speech mouth movement from narration amplitude. Not phoneme-accurate lip-sync.
    mouth_levels=[]
    if audio and os.path.isfile(audio):
        try:
            raw=subprocess.check_output(["ffmpeg","-v","error","-i",audio,"-ac","1","-ar",str(fps),"-f","f32le","-"],stderr=subprocess.DEVNULL)
            count=len(raw)//4
            mouth_levels=list(struct.unpack("<%df"%count,raw[:count*4]))
        except Exception: mouth_levels=[]
    weights=[s["duration"] for s in scenes]; wsum=sum(weights); cursor=1
    for idx,s in enumerate(scenes):
        scene_start=cursor
        scene_end=total_frames if idx==len(scenes)-1 else min(total_frames,scene_start+max(1,int(total_frames*weights[idx]/wsum))-1)
        cursor=scene_end+1
        # Hide non-participating named characters during this scene.
        active=[n for n in chars if n.lower() in s["characters"].lower()] or list(chars)[:1]
        for n,(root,pivots,mouth) in chars.items():
            visible=n in active
            for ob in [root]+[x for x in root.children_recursive]:
                ob.hide_render=not visible; ob.keyframe_insert(data_path="hide_render",frame=scene_start)
            root.location=(0,0,0); root.keyframe_insert(data_path="location",frame=scene_start)
            root.location.x = .25 if idx%2==0 else -.25; root.keyframe_insert(data_path="location",frame=scene_end)
            action_hint=s["action"].lower()+" "+s["animation"].lower()
            swing=.82 if any(k in action_hint for k in ("run","fight","attack","chase")) else (.48 if any(k in action_hint for k in ("walk","move","travel")) else .22)
            for pidx,pivot in enumerate(pivots):
                step=max(3,fps//6)
                for frame in range(scene_start,scene_end+1,step):
                    phase=(frame-scene_start)/fps*2*math.pi*1.4
                    sign=-1 if pidx in (0,3) else 1
                    pivot.rotation_euler.y=math.sin(phase)*swing*sign
                    pivot.keyframe_insert(data_path="rotation_euler",frame=frame)
                pivot.rotation_euler.y=0; pivot.keyframe_insert(data_path="rotation_euler",frame=scene_end)
            if "jump" in action_hint or "leap" in action_hint:
                root.location.z=.48; root.keyframe_insert(data_path="location",frame=(scene_start+scene_end)//2)
                root.location.z=0; root.keyframe_insert(data_path="location",frame=scene_end)
            if mouth_levels:
                for frame in range(scene_start,min(scene_end+1,len(mouth_levels)+1),2):
                    level=abs(mouth_levels[frame-1])
                    mouth.scale.z=.025+min(.11,level*.8)
                    mouth.keyframe_insert(data_path="scale",frame=frame)
        env_for(s,idx)
        # Simple visible props based on scene text.
        cue=(s["props"]+" "+s["action"]+" "+s["location"]).lower()
        if any(k in cue for k in ("sword","weapon","staff")):
            prop=rod("Story prop",(1.1,0,1.0),(1.25,0,2.1),.055,gold)
        elif any(k in cue for k in ("treasure","chest","box")):
            bpy.ops.mesh.primitive_cube_add(size=.8,location=(1.2,0,.45)); prop=bpy.context.object; prop.data.materials.append(gold)
        else: prop=None
        if prop:
            prop.hide_render=True; prop.keyframe_insert(data_path="hide_render",frame=1)
            prop.hide_render=False; prop.keyframe_insert(data_path="hide_render",frame=scene_start)
            prop.hide_render=True; prop.keyframe_insert(data_path="hide_render",frame=scene_end+1)
        # Camera shot changes and scene-specific title/action captions.
        camera_hint=s["camera"].lower()
        cam.data.lens=62 if any(k in camera_hint for k in ("close","portrait")) else (34 if any(k in camera_hint for k in ("wide","establishing")) else 48)
        cam.location=(.5+idx%3,-10,3.6+.35*(idx%2)); cam.keyframe_insert(data_path="location",frame=scene_start)
        cam.location=(-.4+idx%3,-9.1,3.35+.35*(idx%2)); cam.keyframe_insert(data_path="location",frame=scene_end)
        if "pan left" in camera_hint: cam.location.x -= 1.0
        elif "pan right" in camera_hint: cam.location.x += 1.0
        cam.keyframe_insert(data_path="location",frame=scene_end)
        t=title_obj(s["title"],4.05,.38,gold); t.hide_render=True; t.keyframe_insert(data_path="hide_render",frame=1); t.hide_render=False; t.keyframe_insert(data_path="hide_render",frame=scene_start); t.hide_render=True; t.keyframe_insert(data_path="hide_render",frame=scene_end+1)
        cap=title_obj(s["action"],3.35,.17,white); cap.hide_render=True; cap.keyframe_insert(data_path="hide_render",frame=1); cap.hide_render=False; cap.keyframe_insert(data_path="hide_render",frame=scene_start); cap.hide_render=True; cap.keyframe_insert(data_path="hide_render",frame=scene_end+1)
        sc.timeline_markers.new("Scene %02d %s"%(idx+1,s["title"][:32]),frame=scene_start)
    for ob in sc.objects:
        if ob.animation_data and ob.animation_data.action:
            for fc in ob.animation_data.action.fcurves:
                for kp in fc.keyframe_points: kp.interpolation="BEZIER"
    sc.frame_start=1; sc.frame_end=total_frames; sc.render.filepath=out
    sc.view_settings.view_transform="Standard"
    bpy.ops.render.render(animation=True)

def main():
    a=get_args(); story=Path(a.story).read_text(encoding="utf-8"); Path(a.out).parent.mkdir(parents=True,exist_ok=True)
    if os.environ.get("ASTRA_IN_BLENDER")=="1":
        render_in_blender(story,a.audio,a.out,a.width,a.height,a.fps); return
    duration=sum(s["duration"] for s in parse_scenes(story))
    if a.audio and os.path.isfile(a.audio):
        try: duration=max(2,float(subprocess.check_output(["ffprobe","-v","error","-show_entries","format=duration","-of","default=nw=1:nk=1",a.audio],text=True).strip()))
        except Exception: pass
    bed=str(Path(a.out).with_suffix(".ambience.wav")); write_sound_bed(parse_scenes(story),duration,bed)
    env=os.environ.copy(); env["ASTRA_IN_BLENDER"]="1"
    cmd=[os.environ.get("BLENDER_BIN","blender"),"-b","--python",os.path.abspath(__file__),"--","--story",os.path.abspath(a.story),"--audio",a.audio,"--out",os.path.abspath(a.out),"--width",str(a.width),"--height",str(a.height),"--fps",str(a.fps)]
    subprocess.run(cmd,check=True,env=env)
    mux=a.out+".mux.mp4"
    has_narration=bool(a.audio and os.path.isfile(a.audio))
    inputs=["-i",a.out,"-i",a.audio if has_narration else bed]
    if has_narration:
        inputs += ["-i",bed]
        audio_filter="[1:a]volume=1.0[narr];[2:a]volume=0.22[bed];[narr][bed]amix=inputs=2:duration=first:dropout_transition=2[a]"
    else:
        audio_filter="[1:a]volume=0.45[a]"
    subprocess.run(["ffmpeg","-y",*inputs,"-filter_complex",audio_filter,"-map","0:v:0","-map","[a]","-c:v","copy","-c:a","aac","-b:a","160k","-shortest",mux],check=True)
    os.replace(mux,a.out); os.remove(bed)
    print("ASTRA animated 3D preview created:",a.out)
if __name__=="__main__": main()
