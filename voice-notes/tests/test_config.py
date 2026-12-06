from voice_notes import config


def test_initial_prompt_has_no_trigger_words():
    # Whisper can repeat its prompt over silence; triggers in it would create fake findings.
    prompt = config.INITIAL_PROMPT.lower()
    assert not [t for t in config.START_TRIGGERS + config.END_TRIGGERS if t.lower() in prompt]
