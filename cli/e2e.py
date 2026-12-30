"""Run the packaged JAR and exercise the CLI on a private in-memory DB."""
import subprocess
import sys
import time
import http.client
from pathlib import Path


def main():
    jar = next(Path("target").glob("api-chaos-harness-*.jar"))
    proc = subprocess.Popen(["java", "-jar", str(jar), "--server.port=18621",
                             "--spring.datasource.url=jdbc:h2:mem:e2e"])
    try:
        for _ in range(90):
            if proc.poll() is not None:
                raise RuntimeError("JAR exited")
            conn = http.client.HTTPConnection("127.0.0.1", 18621, timeout=1)
            try:
                conn.request("GET", "/runs")
                if conn.getresponse().status == 200:
                    break
            except OSError:
                time.sleep(0.5)
            finally:
                conn.close()
        else:
            raise TimeoutError("JAR startup")
        subprocess.run([sys.executable, "-X", "utf8", "cli/regress.py"], check=True, timeout=90)
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=8)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=5)


if __name__ == "__main__":
    main()
