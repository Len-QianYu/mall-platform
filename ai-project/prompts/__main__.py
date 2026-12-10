import argparse
import json
from prompts.registry import get_prompt, manifest_references


def main():
    parser = argparse.ArgumentParser(description="Inspect versioned developer prompts")
    parser.add_argument("command", choices=("list", "show"))
    parser.add_argument("name", nargs="?")
    parser.add_argument("--version")
    args = parser.parse_args()
    if args.command == "list":
        print(json.dumps(manifest_references(), ensure_ascii=False, indent=2))
    elif args.name:
        print(get_prompt(args.name, args.version).text)
    else:
        parser.error("show requires a prompt name")


if __name__ == "__main__":
    main()
