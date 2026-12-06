#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
QLoRA SFT for the on-board LexiForge specialist.

Run `python train_qlora.py --check-env` first for setup commands and exactly
what is missing on this machine.

Install (CUDA box recommended):
    pip install torch transformers peft trl datasets bitsandbytes accelerate

Run:
    python train_qlora.py --data lora_lexiforge_v1.jsonl --model Qwen/Qwen2.5-1.5B-Instruct --out qlora-lexiforge

Export GGUF Q4_K_M:
    python convert_hf_to_gguf.py qlora-lexiforge/merged --outfile lexiforge-1.5b-Q4_K_M.gguf --outtype q4_k_m

Push to the device:
    python push_model.py lexiforge-1.5b-Q4_K_M.gguf --serial ZT4222BMWN
"""
import argparse
import importlib.util
import random
import sys
from pathlib import Path

REQUIRED = ["torch", "transformers", "peft", "trl", "datasets", "bitsandbytes", "accelerate"]


def check_env() -> list[str]:
    """Print the training-environment status; return the missing modules.

    SW-l6: callers must fail closed on a non-empty return — a CI gate on
    --check-env used to pass on a machine missing torch.
    """
    print("QLoRA environment check")
    missing = []
    for module in REQUIRED:
        available = importlib.util.find_spec(module) is not None
        print(f"  {module:14s} {'OK' if available else 'MISSING'}")
        if not available:
            missing.append(module)

    cuda = False
    if importlib.util.find_spec("torch") is not None:
        import torch
        cuda = torch.cuda.is_available()
        print(f"  CUDA available    {'YES (' + torch.cuda.get_device_name(0) + ')' if cuda else 'NO (CPU only)'}")
        if not cuda:
            # SW-l6: bf16 4-bit training requires CUDA; main() refuses a
            # CPU-only run rather than failing late inside the model load.
            print("  WARNING: bf16 4-bit QLoRA training requires CUDA — "
                  "a CPU-only run will be refused, not started")
    print()
    if missing:
        print("Install: pip install " + " ".join(missing))
    return missing

    base = "Qwen/Qwen2.5-1.5B-Instruct"
    print("\nExact commands:")
    print(f"  python train_qlora.py --data lora_lexiforge_v1.jsonl --model {base} --out qlora-lexiforge")
    print("  python - <<'PY'")
    print("  from peft import AutoPeftModelForCausalLM")
    print("  from transformers import AutoTokenizer")
    print("  m = AutoPeftModelForCausalLM.from_pretrained('qlora-lexiforge')")
    print("  m = m.merge_and_unload()")
    print("  m.save_pretrained('qlora-lexiforge/merged')")
    print("  AutoTokenizer.from_pretrained('" + base + "').save_pretrained('qlora-lexiforge/merged')")
    print("  PY")
    print("  git clone --depth 1 https://github.com/ggml-org/llama.cpp.git")
    print("  python llama.cpp/convert_hf_to_gguf.py qlora-lexiforge/merged \\")
    print("      --outfile lexiforge-1.5b-Q4_K_M.gguf --outtype q4_k_m")
    print("  python push_model.py lexiforge-1.5b-Q4_K_M.gguf --serial ZT4222BMWN")


def main() -> None:
    parser = argparse.ArgumentParser(description="QLoRA SFT for LexiForge")
    parser.add_argument("--check-env", action="store_true", help="Check training dependencies and print commands")
    parser.add_argument("--data", type=Path, default=Path("lora_lexiforge_v1.jsonl"))
    parser.add_argument("--model", default="Qwen/Qwen2.5-1.5B-Instruct")
    parser.add_argument("--out", default="qlora-lexiforge")
    parser.add_argument("--epochs", type=float, default=1.0)
    parser.add_argument("--batch", type=int, default=2)
    parser.add_argument("--max-seq-len", type=int, default=2048)
    parser.add_argument("--seed", type=int, default=42,
                        help="Seed for Python, torch (+CUDA) and numpy RNGs (SW-l6: "
                        "training runs were previously unseeded and non-reproducible)")
    args = parser.parse_args()

    if args.check_env:
        # SW-l6: fail closed — exit non-zero when anything is missing.
        missing = check_env()
        if missing:
            print(f"error: {len(missing)} required module(s) missing: {', '.join(missing)}", file=sys.stderr)
            raise SystemExit(1)
        return

    from datasets import load_dataset
    from peft import LoraConfig
    from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig
    from trl import SFTConfig, SFTTrainer

    import torch

    # SW-l6: seed every RNG up front so runs are reproducible.
    random.seed(args.seed)
    torch.manual_seed(args.seed)
    if torch.cuda.is_available():
        torch.cuda.manual_seed_all(args.seed)
    try:
        import numpy as np

        np.random.seed(args.seed % (2**32))
    except ImportError:
        pass

    # SW-l6: bf16 4-bit QLoRA requires CUDA — refuse a CPU-only run here
    # with a clear message instead of failing late inside the model load.
    if not torch.cuda.is_available():
        print(
            "error: no CUDA device found — this script trains 4-bit QLoRA "
            "with bf16 compute, which requires CUDA. Refusing a CPU-only run.",
            file=sys.stderr,
        )
        raise SystemExit(1)

    dataset = load_dataset("json", data_files=str(args.data), split="train")
    tokenizer = AutoTokenizer.from_pretrained(args.model, use_fast=True)
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token

    quantization = BitsAndBytesConfig(
        load_in_4bit=True,
        bnb_4bit_quant_type="nf4",
        bnb_4bit_use_double_quant=True,
        bnb_4bit_compute_dtype="bfloat16",
    )
    model = AutoModelForCausalLM.from_pretrained(
        args.model,
        quantization_config=quantization,
        device_map="auto",
        trust_remote_code=False,
    )
    model.config.use_cache = False

    lora = LoraConfig(
        r=16,
        lora_alpha=32,
        lora_dropout=0.05,
        bias="none",
        task_type="CAUSAL_LM",
        target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"],
    )

    training_args = SFTConfig(
        output_dir=args.out,
        num_train_epochs=args.epochs,
        per_device_train_batch_size=args.batch,
        gradient_accumulation_steps=8,
        learning_rate=2e-4,
        lr_scheduler_type="cosine",
        warmup_ratio=0.03,
        logging_steps=20,
        save_strategy="epoch",
        bf16=True,
        max_length=args.max_seq_len,
        dataset_kwargs={"add_special_tokens": False},
    )
    trainer = SFTTrainer(
        model=model,
        args=training_args,
        train_dataset=dataset,
        processing_class=tokenizer,
        peft_config=lora,
    )
    trainer.train()
    trainer.save_model(args.out)
    print(f"adapter saved to {args.out}; merge before GGUF export")


if __name__ == "__main__":
    main()
