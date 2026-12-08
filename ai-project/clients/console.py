"""Write concise runtime and evaluation messages to the process terminal."""
import threading

OUTPUT_LOCK = threading.Lock()


def emit(category, message):
    # A closed terminal must not interrupt a customer request.
    try:
        with OUTPUT_LOCK:
            print(f"[{category}] {message}", flush=True)
    except (OSError, ValueError):
        pass
