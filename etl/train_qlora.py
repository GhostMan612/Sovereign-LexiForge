#!/usr/bin/env python3
"""
QLoRA SFT for the on-board LexiForge specialist.

Install (CUDA box recommended):
    pip install torch transformers peft trl datasets bitsandbytes accelerate

Run:
    python train_qlora.py \
        --data lora_lexiforge_v1.jsonl \
        --model Qwen/Qwen2.5-1.5B-Instruct \
        --out qlora-lexiforge

Export GGUF Q4_K_M (from llama.cpp):
    python convert_hf_to_gguf.py qlora-lexiforge/merged \
        --outfile lexiforge-1.5b-Q4_K_M.gguf --outtype q4_k_m
    ./llama-quantize qlora-lexiforge/merged/gguf/f16.gguf \
        lexiforge-1.5b-Q4_K_M.gguf Q4_K_M

Then push the .gguf to the device:
    adb -s ZT4222BMWN shell mkdir -p /data/local/tmp/models
    adb -s ZT4222BMWN push lexiforge-1.5b-Q4_K_M.gguf /data/local/tmp/models/
    adb -s ZT4222BMWN shell run-as com.sovereign.lexiforge mkdir -p files/models
    adb -s ZT4222BMWN shell chmod 666 /data/local/tmp/models/lexiforge-1.5b-Q4_K_M.gguf
    adb -s ZT4222BMWN shell run-as com.sovereign.lexiforge cp \
        /data/local/tmp/models/lexiforge-1.5b-Q4_K_M.gguf files/models/
"""
import argparse
from pathlib import Path

from datasets import load_dataset
from peft import LoraConfig
from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig
from trl import SFTConfig, SFTTrainer


def main() -> None:
    parser = argparse.ArgumentParser(description="QLoRA SFT for LexiForge")
    parser.add_argument("--data", type=Path, default=Path("lora_lexiforge_v1.jsonl"))
    parser.add_argument("--model", default="Qwen/Qwen2.5-1.5B-Instruct")
    parser.add_argument("--out", default="qlora-lexiforge")
    parser.add_argument("--epochs", type=float, default=1.0)
    parser.add_argument("--batch", type=int, default=2)
    parser.add_argument("--max-seq-len", type=int, default=2048)
    args = parser.parse_args()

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
