import sys
from pathlib import Path

# Make build_seed importable from tests without installing anything.
sys.path.insert(0, str(Path(__file__).resolve().parent))
