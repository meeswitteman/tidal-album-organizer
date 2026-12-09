from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException
from sqlalchemy.orm import Session
from typing import List
from ..database import get_db
from ..models import Tag
from ..schemas import TagCreate, TagResponse
from ..services.tag_playlist_sync import reconcile_tag, reconcile_all, delete_tag_playlist, queue_playlist_deletion

router = APIRouter(prefix="/tags", tags=["tags"])


@router.get("", response_model=List[TagResponse])
def list_tags(db: Session = Depends(get_db)):
    return db.query(Tag).order_by(Tag.name).all()


@router.post("", response_model=TagResponse, status_code=201)
def create_tag(body: TagCreate, background_tasks: BackgroundTasks, db: Session = Depends(get_db)):
    existing = db.query(Tag).filter(Tag.name == body.name).first()
    if existing:
        raise HTTPException(status_code=409, detail="Tag already exists")
    tag = Tag(name=body.name, color=body.color)
    db.add(tag)
    db.commit()
    db.refresh(tag)
    background_tasks.add_task(reconcile_tag, tag.id)
    return tag


@router.post("/sync-tidal")
def sync_tags_to_tidal():
    """Alle tags als Tidal-playlists synchroniseren; geeft per tag de wijzigingen terug."""
    return reconcile_all()


@router.patch("/{tag_id}", response_model=TagResponse)
def update_tag(tag_id: int, body: TagCreate, background_tasks: BackgroundTasks, db: Session = Depends(get_db)):
    tag = db.query(Tag).filter(Tag.id == tag_id).first()
    if not tag:
        raise HTTPException(status_code=404, detail="Tag not found")
    renamed = tag.name != body.name
    tag.name = body.name
    tag.color = body.color
    db.commit()
    db.refresh(tag)
    if renamed:
        background_tasks.add_task(reconcile_tag, tag.id)
    return tag


@router.delete("/{tag_id}", status_code=204)
def delete_tag(tag_id: int, background_tasks: BackgroundTasks, db: Session = Depends(get_db)):
    tag = db.query(Tag).filter(Tag.id == tag_id).first()
    if not tag:
        raise HTTPException(status_code=404, detail="Tag not found")
    playlist_id = tag.tidal_playlist_id
    queue_playlist_deletion(db, playlist_id)
    db.delete(tag)
    db.commit()
    background_tasks.add_task(delete_tag_playlist, playlist_id)
