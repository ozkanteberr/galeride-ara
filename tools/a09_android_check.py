"""Run controlled A09 URI indexing and A08 storage regressions on a chosen device."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--adb',default='adb');p.add_argument('--serial',required=True)
    p.add_argument('--visual-model',type=Path,required=True);p.add_argument('--output',type=Path,required=True)
    p.add_argument('--app-apk',type=Path);p.add_argument('--test-apk',type=Path)
    args=p.parse_args();root=Path(__file__).resolve().parents[1]
    manifest=json.loads((root/'docs/MODEL_RUNTIME_MANIFEST.json').read_text('utf-8'))
    expected=manifest['components']['image_onnx']['sha256']
    with args.visual_model.open('rb') as f: actual=hashlib.file_digest(f,'sha256').hexdigest()
    if actual!=expected:p.error('Visual model checksum mismatch')
    if bool(args.app_apk)!=bool(args.test_apk):p.error('Supply both APKs together')
    adb=[args.adb,'-s',args.serial]
    def run(*command,timeout=180):
        r=subprocess.run(adb+list(command),capture_output=True,check=True,timeout=timeout)
        return r.stdout.decode('utf-8',errors='replace')
    if args.app_apk:
        print(run('install','-r',str(args.app_apk)),flush=True)
        print(run('install','-r',str(args.test_apk)),flush=True)
    run('shell','run-as','com.galeriara','mkdir','-p','files/a09')
    remote='/sdcard/Android/data/com.galeriara/files/a09/visual.onnx'
    run('shell','mkdir','-p','/sdcard/Android/data/com.galeriara/files/a09')
    try: matches=run('shell','run-as','com.galeriara','sha256sum',remote).split()[0]==expected
    except (subprocess.CalledProcessError,IndexError):matches=False
    if not matches:
        print('Pushing verified visual model to app-specific external files...',flush=True)
        print(run('push',str(args.visual_model),remote),flush=True)
    if run('shell','run-as','com.galeriara','sha256sum',remote).split()[0]!=expected:
        raise RuntimeError('Device model checksum mismatch after transfer')
    path=remote
    args.output.parent.mkdir(parents=True,exist_ok=True);args.output.unlink(missing_ok=True)
    out=run('shell','am','instrument','-w','-r','-e','visualModelPath',path,'-e','class',
        'com.galeriara.data.indexing.A09InstrumentedTest,com.galeriara.data.vectors.RoomVectorRepositoryInstrumentedTest',
        'com.galeriara.test/androidx.test.runner.AndroidJUnitRunner',timeout=600)
    args.output.with_suffix('.instrumentation.txt').write_text(out,'utf-8')
    print(out,flush=True)
    if 'OK (17 tests)' not in out or 'FAILURES!!!' in out:raise RuntimeError('A09 tests failed')
    report=json.loads(run('exec-out','run-as','com.galeriara','cat','files/a09/report.json'))
    assert report['status']=='passed' and report['model_revision']==manifest['revision']
    report.update(passed_tests=17,a09_tests=5,a08_regression_tests=12,visual_sha256=expected)
    args.output.write_text(json.dumps(report,indent=2)+'\n','utf-8')
    print('A09 verified:',args.output)

if __name__=='__main__':main()
