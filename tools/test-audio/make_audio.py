# Makes test audiobooks. Every file carries a tone whose pitch tells the time: in second n the
# frequency is 400 + 10*(n % 100) Hz, so a decoder test can check that seeking lands where it says.
import subprocess, sys, os, math, struct, wave, concurrent.futures as cf
ff, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
def wav(path, secs, rate=22050):
    data = bytearray(); ph = 0.0
    for n in range(secs):
        step = 2*math.pi*(400 + 10*(n % 100))/rate
        for _ in range(rate):
            ph += step
            data += struct.pack('<h', int(9000*math.sin(ph)))
    with wave.open(path, 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate); w.writeframes(bytes(data))
src = os.path.join(out, '..', 'src100.wav'); wav(src, 100)
def run(args):
    r = subprocess.run([ff, '-hide_banner', '-loglevel', 'error', '-y'] + args, capture_output=True, text=True)
    return r.stderr.strip()
def lib(*p):
    path = os.path.join(out, 'library', *p); os.makedirs(os.path.dirname(path), exist_ok=True); return path
def fmt(name):
    path = os.path.join(out, 'formats', name); os.makedirs(os.path.dirname(path), exist_ok=True); return path
cover = os.path.join(out, '..', 'cover.jpg'); run(['-f','lavfi','-i','gradients=s=600x600:c0=0x203a8f:c1=0xe07b39:n=2','-frames:v','1',cover])
meta = os.path.join(out, '..', 'chap.txt')
with open(meta, 'w', encoding='utf-8') as f:
    f.write(';FFMETADATA1\ntitle=The Time Machine\nalbum=The Time Machine\nartist=H. G. Wells\ncomposer=Test Reader\ndate=1895\ncomment=A scientist travels eight hundred thousand years into the future.\n')
    for i,(a,b) in enumerate([(0,30),(30,60),(60,100)]):
        f.write(f'[CHAPTER]\nTIMEBASE=1/1000\nSTART={a*1000}\nEND={b*1000}\ntitle=Chapter {i+1}: {["The Inventor","The Traveller Returns","The Golden Age"][i]}\n')
jobs = []
# Library with covers, chapters, folders, discs and series.
jobs.append(['-i',src,'-i',meta,'-i',cover,'-map','0:a','-map','2:v','-map_metadata','1','-c:a','aac','-b:a','64k','-c:v','copy','-disposition:v','attached_pic','-f','mp4',lib('H. G. Wells','The Time Machine.m4b')])
for i in range(1, 12):
    jobs.append(['-ss',str((i-1)*8),'-t','20','-i',src,'-metadata','album=Moby-Dick','-metadata','artist=Herman Melville','-metadata',f'title=Part {i}: The Sea','-metadata',f'track={i}/11','-c:a','libmp3lame','-b:a','64k',lib('Herman Melville','Moby Dick',f'Moby Dick {i}.mp3')])
for d in (1,2):
    for t in (1,2,3):
        jobs.append(['-t','15','-i',src,'-c:a','wmav2','-b:a','64k',lib('Jane Austen','Emma',f'CD{d}',f'Track {t}.wma')])
for n,t in ((1,'A Study in Scarlet'),(2,'The Sign of the Four')):
    jobs.append(['-t','40','-i',src,'-metadata',f'album={t}','-metadata','artist=Arthur Conan Doyle','-c:a','libopus','-b:a','32k',lib('Arthur Conan Doyle','Sherlock Holmes',f'{n:02d} - {t}','book.opus')])
jobs.append(['-t','60','-i',src,'-c:a','flac',lib('Mary Shelley - Frankenstein.flac')])
# One file per format, for decoder checks.
F = {'mp3cbr.mp3':['libmp3lame','-b:a','64k'],'mp3vbr.mp3':['libmp3lame','-q:a','5'],'aac.m4a':['aac','-b:a','64k'],'alac.m4a':['alac'],
 'adts.aac':['aac','-b:a','64k'],'vorbis.ogg':['libvorbis'],'opus.opus':['libopus'],'speex.spx':['libspeex','-ar','16000'],'flac.flac':['flac'],
 'pcm.wav':['pcm_s16le'],'pcm24.wav':['pcm_s24le'],'adpcm.wav':['adpcm_ima_wav'],'alaw.wav':['pcm_alaw'],'aiff.aiff':['pcm_s16be'],'au.au':['pcm_s16be'],
 'caf.caf':['pcm_s16le'],'wmav1.wma':['wmav1','-b:a','64k'],'wmav2.wma':['wmav2','-b:a','64k'],'wavpack.wv':['wavpack'],'tta.tta':['tta'],'ac3.ac3':['ac3','-ar','44100'],
 'eac3.eac3':['eac3','-ar','44100'],'dts.dts':['dca','-strict','-2','-ar','44100'],'mka.mka':['libopus'],'webm.webm':['libopus'],'amrnb.amr':['libopencore_amrnb','-ar','8000','-b:a','12.2k'],
 'amrwb.awb':['libvo_amrwbenc','-ar','16000'],'mp2.mp2':['mp2','-ar','44100'],'gsm.wav':['libgsm_ms','-ar','8000'],'ra144.rm':['real_144','-ar','8000'],'w64.w64':['pcm_s16le'],
 'truehd.thd':['truehd','-strict','-2','-ar','48000'],'surround.flac':['flac','-ac','6']}
for name,(c,*rest) in F.items():
    # Without the Xing header there is nothing in the file to tell its length.
    extra = ['-write_xing','0'] if name=='mp3vbr.mp3' else []
    if name.endswith(('.awb',)): extra += ['-f','amr']
    jobs.append(['-i',src,'-c:a',c]+rest+extra+[fmt(name)])
# Pictures and chapter names in tracks of their own, stored in between the sound.
jobs.append(['-i',src,'-i',meta,'-loop','1','-framerate','1','-t','100','-i',cover,'-map','0:a','-map','2:v','-map_metadata','1','-c:a','aac','-b:a','64k','-c:v','mjpeg','-f','mp4',fmt('chapters.m4b')])
# Two hours with a variable bitrate: the seek table in the file is only good to half a minute.
long = os.path.join(out, 'long', 'long.mp3'); os.makedirs(os.path.dirname(long), exist_ok=True)
jobs.append(['-stream_loop','71','-i',src,'-c:a','libmp3lame','-ar','16000','-q:a','9',long])
# Seven hours: long enough for the reader that looks frames up in the file.
jobs.append(['-stream_loop','251','-i',src,'-c:a','aac','-ar','8000','-b:a','8k','-f','mp4',os.path.join(out,'long','long.m4b')])
with cf.ThreadPoolExecutor(8) as ex:
    for j, e in zip(jobs, ex.map(run, jobs)):
        if e: print(os.path.basename(j[-1]), '->', e.splitlines()[-1][:160])
open(fmt('broken.mp3'),'wb').write(b'not audio at all' * 200)
print('files', sum(len(f) for _,_,f in os.walk(out)))
