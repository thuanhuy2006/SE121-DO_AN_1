import socket
import concurrent.futures

def check_port(port):
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.settimeout(0.3)
    try:
        s.connect(('192.168.1.7', port))
        s.close()
        return port
    except Exception:
        return None

ports_to_test = range(30000, 50000)
print("Scanning 192.168.1.7 from 30000 to 50000...")
with concurrent.futures.ThreadPoolExecutor(max_workers=100) as executor:
    results = executor.map(check_port, ports_to_test)
    for p in results:
        if p is not None:
            print(f"FOUND OPEN PORT: {p}")
