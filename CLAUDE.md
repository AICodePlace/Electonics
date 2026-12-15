# Notes for AI agents

## Board Database (`docs/`)
When the user sends a photo of an electronic board or asks to add/update a board,
follow `docs/AI_INSTRUCTIONS.md`: edit `docs/data/boards.csv`, save the photo to
`docs/data/photos/<id>.jpg`, run `python3 docs/tools/validate.py`, then commit.

## ImageGen server (`colabimagegen/`)
To install, deploy or update the ImageGen backend on the user's Ubuntu server, follow
`colabimagegen/DEPLOY_SERVER.md` step by step. Manage models, LoRAs and tokens through the API with
`colabimagegen/backend/imggenctl.py`. Never commit the API key or tokens.
