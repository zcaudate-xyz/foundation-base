"""Build the .9 environment release from the immutable preview-groups baseline and shared sources."""
from pathlib import Path
import zipfile,subprocess
root=Path(__file__).resolve().parents[1]
baseline='4.1.9-preview-groups.1'
base=Path.home()/'.m2/repository/xyz/zcaudate/app.manage'/baseline
out=root/'target/app-manage-environments';out.mkdir(parents=True,exist_ok=True)
version='4.1.9-web-pipeline.9'
with zipfile.ZipFile(base/f'app.manage-{baseline}.jar') as z:
 files={n:z.read(n) for n in z.namelist() if not n.endswith('/') and not n.startswith('META-INF/maven/')}
for directory in ['src-config','resources-config']:
 for f in (root/directory).rglob('*'):
  if f.is_file():files[str(f.relative_to(root/directory))]=f.read_bytes()
# Preserve the shipped workbench controller and build UI, adding only the environment entry.
server=files['app/manage/server.clj'].decode()
marker='      (cond\n        (str/starts-with? path "/api/v1")'
assert marker in server
server=server.replace(marker,'''      (cond
        (and (= method "GET") (= path "/environments"))
        (let [url ((requiring-resolve 'app.manage.environments/ensure-console!)
                   (str (manage/project-root ((:supplier server)))))]
          (.set (.getResponseHeaders exchange) "Location" url)
          (.sendResponseHeaders exchange 302 -1) (.close exchange))
        (str/starts-with? path "/api/v1")''')
server=server.replace('<body><div id=\\"app-manage-root\\">','<body><a href=\\"/environments\\" style=\\"position:fixed;right:16px;top:12px;z-index:10000\\">Environments</a><div id=\\"app-manage-root\\">')
files['app/manage/server.clj']=server.encode()
jar=out/f'app.manage-{version}.jar'
with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as z:
 for name,content in sorted(files.items()):z.writestr(name,content)
pom=out/'pom.xml';pom.write_text((base/f'app.manage-{baseline}.pom').read_text().replace(baseline,version))
subprocess.run(['mvn','-q','install:install-file',f'-Dfile={jar}',f'-DpomFile={pom}'],check=True)
print(version)
