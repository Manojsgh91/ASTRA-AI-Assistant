#!/usr/bin/env python3
"""ASTRA's free procedural 3D storyboard renderer.
Run with Blender's bundled Python: blender -b --python blender_story_renderer.py -- --story story.txt --audio narration.wav --out ASTRA-3D-Story.mp4
Creates a stylised, animated 3D short from ASTRA's numbered storyboard. This is a starter renderer, not a text-to-mesh or photorealistic character model.
"""
import argparse, math, os, re, subprocess, sys, tempfile
from pathlib import Path

def args_after_double_dash():
    argv = sys.argv[sys.argv.index("--")+1:] if "--" in sys.argv else []
    p=argparse.ArgumentParser()
    p.add_argument("--story",required=True); p.add_argument("--audio",required=True); p.add_argument("--out",required=True)
    return p.parse_args(argv)

def parse_scenes(text):
    chunks=re.split(r"(?im)(?=^SCENE\s+\d+)", text)
    scenes=[]
    for chunk in chunks:
        m=re.search(r"(?im)^SCENE\s+(\d+)\s*[—:-]?\s*(.*)$",chunk)
        if not m: continue
        def field(label, default=""):
            x=re.search(r"(?im)^"+re.escape(label)+r"\s*:\s*(.*(?:\n(?![A-Z][A-Za-z /()_-]{2,}:).*)*)",chunk)
            return re.sub(r"\s+"," ",x.group(1)).strip() if x else default
        dm=re.search(r"(?im)^Duration\s*:\s*(\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m)?",chunk)
        dur=float(dm.group(1)) if dm else 6.0
        if dm and (dm.group(2) or "").lower().startswith(("m","min")): dur*=60
        scenes.append({"title":m.group(2).strip() or "Scene "+m.group(1),"duration":max(2,min(dur,60)),
          "location":field("Location and environment","A cinematic fantasy landscape"),
          "action":field("Visual action","The hero looks around, then takes a confident step forward."),
          "characters":field("Characters visible","Main character"),
          "appearance":field("Character appearance","Consistent stylised hero, detailed costume and expressive face"),
          "camera":field("Camera shot and movement","Slow cinematic camera push-in"),
          "sound":field("Sound effects","")})
    if not scenes: scenes=[{"title":"The Beginning","duration":8,"location":"A beautiful fantasy valley","action":text[:500],"characters":"Main character","appearance":"Stylised story hero","camera":"Slow push-in","sound":""}]
    return scenes[:30]

def run_blender(story, audio, out):
    import bpy
    from mathutils import Vector
    scenes=parse_scenes(story)
    # Start clean.
    bpy.ops.object.select_all(action='SELECT'); bpy.ops.object.delete(use_global=False)
    for datablocks in (bpy.data.meshes,bpy.data.curves,bpy.data.cameras,bpy.data.lights,bpy.data.materials):
        pass
    sc=bpy.context.scene
    sc.render.engine='BLENDER_EEVEE_NEXT' if 'BLENDER_EEVEE_NEXT' in bpy.types.RenderSettings.bl_rna.properties['engine'].enum_items.keys() else 'BLENDER_EEVEE'
    sc.render.resolution_x=1280; sc.render.resolution_y=720; sc.render.resolution_percentage=100
    sc.render.fps=24; sc.render.image_settings.file_format='FFMPEG'; sc.render.ffmpeg.format='MPEG4'; sc.render.ffmpeg.codec='H264'; sc.render.ffmpeg.constant_rate_factor='MEDIUM'
    sc.world.color=(0.025,0.035,0.07)
    def mat(name,color,metal=0):
        m=bpy.data.materials.new(name); m.diffuse_color=(*color,1); m.metallic=metal; m.roughness=.42; return m
    skin=mat('Warm skin',(0.72,.43,.28)); cloth=mat('Hero costume',(0.04,.22,.48),.25); gold=mat('Gold details',(.95,.58,.08),.65); dark=mat('Dark details',(.025,.035,.055)); ground=mat('Ground',(.045,.09,.12)); white=mat('Eye white',(.95,.95,.9))
    def uv(name,loc,scale,material):
        bpy.ops.mesh.primitive_uv_sphere_add(segments=24,ring_count=16,location=loc); o=bpy.context.object; o.name=name; o.scale=scale; o.data.materials.append(material); bpy.ops.object.shade_smooth(); return o
    def cyl(name,a,b,r,material):
        mid=(Vector(a)+Vector(b))/2; vec=Vector(b)-Vector(a)
        bpy.ops.mesh.primitive_cylinder_add(vertices=16,radius=r,depth=vec.length,location=mid); o=bpy.context.object; o.name=name; o.data.materials.append(material); o.rotation_mode='QUATERNION'; o.rotation_quaternion=vec.to_track_quat('Z','Y'); return o
    # Hero: deliberately simple stylised 3D body with a stable appearance.
    root=bpy.data.objects.new('HERO_ROOT',None); sc.collection.objects.link(root)
    body=uv('Hero torso',(0,0,1.35),(.48,.3,.68),cloth)
    head=uv('Hero head',(0,0,2.25),(.38,.34,.43),skin)
    hair=uv('Hero hair',(0,.015,2.52),(.39,.35,.23),dark)
    eye1=uv('Left eye',(-.14,-.315,2.31),(.055,.035,.07),white); eye2=uv('Right eye',(.14,-.315,2.31),(.055,.035,.07),white)
    pupil1=uv('Left pupil',(-.14,-.348,2.31),(.023,.014,.035),dark); pupil2=uv('Right pupil',(.14,-.348,2.31),(.023,.014,.035),dark)
    belt=cyl('Hero belt',(-.35,0,.95),(.35,0,.95),.055,gold)
    limbs=[]
    for side in (-1,1):
        limbs.append(cyl('Arm', (side*.38,0,1.72),(side*.72,0,1.1),.12,skin))
        limbs.append(cyl('Leg',(side*.2,0,.82),(side*.24,0,.12),.15,cloth))
        uv('Boot',(side*.24,-.08,.1),(.2,.32,.12),dark)
    hero=[body,head,hair,eye1,eye2,pupil1,pupil2,belt]+limbs
    for ob in hero:
        ob.parent=root
    bpy.ops.mesh.primitive_plane_add(size=200, location=(0,0,-.04)); floor=bpy.context.object; floor.name='Environment floor'; floor.data.materials.append(ground)
    # distant stylised mountains/buildings as low-poly silhouettes
    for i in range(9):
        x=(i-4)*2.8
        bpy.ops.mesh.primitive_cone_add(vertices=5,radius1=1.8,radius2=.0,depth=3+((i*7)%4),location=(x,5,1.2))
        o=bpy.context.object; o.name='Distant scenery'; o.data.materials.append(mat('Scenery '+str(i),(.035+.01*(i%3),.09+.015*(i%4),.16+.02*(i%2))))
    # Camera and cinematic lighting
    bpy.ops.object.camera_add(location=(4,-9,4.0)); cam=bpy.context.object; sc.camera=cam
    cam.rotation_euler=(Vector((0,0,1.35))-cam.location).to_track_quat('-Z','Y').to_euler(); cam.data.lens=48
    bpy.ops.object.light_add(type='AREA', location=(0,-4,7)); key=bpy.context.object; key.data.energy=1500; key.data.shape='DISK'; key.data.size=6
    bpy.ops.object.light_add(type='AREA', location=(-4,2,4)); fill=bpy.context.object; fill.data.energy=900; fill.data.color=(.28,.55,1); fill.data.size=5
    # 3D text labels for scene title; visible as in-world cinematic title.
    def text_obj(body,loc,size,material):
        cu=bpy.data.curves.new('Scene title','FONT'); cu.body=body[:75]; cu.size=size; cu.extrude=.002
        ob=bpy.data.objects.new('Scene title',cu); sc.collection.objects.link(ob); ob.location=loc; ob.rotation_euler=(math.radians(90),0,0); cu.materials.append(material); return ob
    # Scene timings are fitted to narration length when supplied.
    total_frames=max(24,int(sum(s['duration'] for s in scenes)*24))
    if audio and os.path.isfile(audio):
        try:
            probe=subprocess.check_output(['ffprobe','-v','error','-show_entries','format=duration','-of','default=nw=1:nk=1',audio],text=True).strip()
            audio_seconds=float(probe); total_frames=max(48,int(audio_seconds*24))
        except Exception: pass
    weights=[s['duration'] for s in scenes]; weight_sum=sum(weights)
    cursor=1
    for idx,s in enumerate(scenes):
        start=cursor; end=total_frames if idx==len(scenes)-1 else cursor+max(24,int(total_frames*weights[idx]/weight_sum))-1
        cursor=end+1
        # Location and action drive on-screen text and a subtle movement variation.
        title=text_obj(s['title'],(-3.8,0,4.0),.42,gold)
        title.hide_render=True; title.keyframe_insert(data_path='hide_render',frame=max(1,start-1))
        title.hide_render=False; title.keyframe_insert(data_path='hide_render',frame=start)
        title.keyframe_insert(data_path='location',frame=start); title.location.z=4.2; title.keyframe_insert(data_path='location',frame=min(end,start+18))
        title.hide_render=True; title.keyframe_insert(data_path='hide_render',frame=min(total_frames,end+1))
        # Alternate walking/turning/raising arms to create visible continuous motion.
        root.location=(0,0,0); root.keyframe_insert(data_path='location',frame=start)
        root.location=(.45 if idx%2==0 else -.35,0,0); root.keyframe_insert(data_path='location',frame=end)
        root.rotation_euler.z=0; root.keyframe_insert(data_path='rotation_euler',frame=start)
        root.rotation_euler.z=.16 if idx%2==0 else -.16; root.keyframe_insert(data_path='rotation_euler',frame=end)
        # Camera changes gently between shots.
        cam.location=(4+idx%3,-9,4.0+.25*(idx%2)); cam.keyframe_insert(data_path='location',frame=start)
        cam.location=(3.6+idx%3,-8.3,3.8+.25*(idx%2)); cam.keyframe_insert(data_path='location',frame=end)
        # Add an action caption so the visual storyboard is represented.
        caption=text_obj((s['action'] or s['location'])[:115],(-3.8,0,3.35),.19,white)
        caption.hide_render=True; caption.keyframe_insert(data_path='hide_render',frame=max(1,start-1))
        caption.hide_render=False; caption.keyframe_insert(data_path='hide_render',frame=start)
        caption.keyframe_insert(data_path='location',frame=start)
        caption.keyframe_insert(data_path='location',frame=end)
        caption.hide_render=True; caption.keyframe_insert(data_path='hide_render',frame=min(total_frames,end+1))
        # Mark scene boundaries with metadata for later editing.
        sc.timeline_markers.new('Scene %02d: %s'%(idx+1,s['title'][:40]),frame=start)
    for ob in sc.objects:
        if ob.animation_data and ob.animation_data.action:
            for fc in ob.animation_data.action.fcurves:
                for kp in fc.keyframe_points: kp.interpolation='BEZIER'
    sc.frame_start=1; sc.frame_end=total_frames; sc.render.filepath=out
    sc.view_settings.view_transform='Standard'
    bpy.ops.render.render(animation=True)
    return total_frames

def main():
    a=args_after_double_dash()
    story=Path(a.story).read_text(encoding='utf-8')
    Path(a.out).parent.mkdir(parents=True,exist_ok=True)
    # Blender execution uses this same file; distinguish outer Python from Blender.
    if os.environ.get('ASTRA_INSIDE_BLENDER')=='1':
        run_blender(story,a.audio,a.out); return
    blender=os.environ.get('BLENDER_BIN','blender')
    env=os.environ.copy(); env['ASTRA_INSIDE_BLENDER']='1'
    cmd=[blender,'-b','--python',os.path.abspath(__file__),'--','--story',os.path.abspath(a.story),'--audio',os.path.abspath(a.audio),'--out',os.path.abspath(a.out)]
    subprocess.run(cmd,check=True,env=env)
    if a.audio and os.path.isfile(a.audio):
        mux=a.out+'.mux.mp4'
        subprocess.run(['ffmpeg','-y','-i',a.out,'-i',a.audio,'-map','0:v:0','-map','1:a:0','-c:v','copy','-c:a','aac','-b:a','192k','-shortest',mux],check=True)
        os.replace(mux,a.out)
    print('ASTRA 3D video ready:',a.out)
if __name__=='__main__': main()
