package dev.kimihakiwi.artprotect;

public record RepairResult(Status status,int committedChanges,int verifiedWorldChanges,int planned,String message) {
    public enum Status {COMPLETED,STOPPED,UNCERTAIN}
}
